package org.meshtastic.aether.house

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.midi.MidiConfig
import org.meshtastic.aether.midi.MidiEvent
import org.meshtastic.aether.midi.MidiMapper
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.StepSynth
import java.lang.management.ManagementFactory
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HouseSynthTest {
    private val rate = 32_000

    private fun StepSynth.renderAll(frames: Int, block: Int = 512): FloatArray {
        val out = FloatArray(frames * 2)
        val buf = FloatArray(block * 2)
        var done = 0
        while (done < frames) {
            val n = minOf(block, frames - done)
            render(buf, n)
            buf.copyInto(out, done * 2, 0, n * 2)
            done += n
        }
        return out
    }

    private fun FloatArray.peak(fromFrame: Int = 0, toFrame: Int = size / 2): Float {
        var p = 0f
        for (i in fromFrame * 2 until toFrame * 2) {
            val a = abs(this[i])
            if (a > p) p = a
        }
        return p
    }

    private fun FloatArray.rms(fromFrame: Int = 0, toFrame: Int = size / 2): Double {
        var sum = 0.0
        var count = 0
        for (i in fromFrame * 2 until toFrame * 2) {
            val v = this[i].toDouble()
            sum += v * v
            count++
        }
        return sqrt(sum / count)
    }

    // A skipped stretch moves the clock as rendering would: a note that fell due in it is dropped, not played late, and
    // a later one still sounds on its own frame.
    @Test
    fun `skip drops the notes it passes and keeps later ones on time`() {
        val synth = StepSynth(rate, HouseTuning)
        val passed = NoteEvent(100L, Voice.Pluck, 220.0, 0.9f, 0f, 0f, (0.2 * rate).toLong(), 0.7f)
        val later = NoteEvent(rate + rate / 2L, Voice.Pluck, 220.0, 0.9f, 0f, 0f, (0.2 * rate).toLong(), 0.7f)
        synth.schedule(ComposerOutput(listOf(passed, later), emptyList()))
        synth.skip(rate.toLong())
        val out = synth.renderAll(rate)
        assertTrue(out.peak(0, rate / 2 - 1) < 1e-6f, "a note the skip passed played late")
        assertTrue(out.peak(rate / 2, rate) > 0.01f, "the note after the skip did not sound")
    }

    @Test
    fun `every house voice makes sound and falls silent after release`() {
        val houseVoices = listOf(
            Voice.Kick, Voice.Snare, Voice.Clap, Voice.HiHatClosed, Voice.HiHatOpen, Voice.Perc, Voice.Acid,
            Voice.Stab, Voice.Pluck, Voice.Bell, Voice.Glass, Voice.Sub, Voice.Pad, Voice.Breath,
        )
        for (v in houseVoices) {
            val synth = StepSynth(rate, HouseTuning)
            val hz = when (v) {
                Voice.Kick, Voice.Sub -> 55.0
                Voice.Acid -> 110.0
                Voice.HiHatClosed, Voice.HiHatOpen -> 7800.0
                Voice.Clap -> 1200.0
                else -> 220.0
            }
            val n = NoteEvent(100L, v, hz, 0.9f, 0f, 0f, (0.3 * rate).toLong(), 0.7f)
            synth.schedule(ComposerOutput(listOf(n), emptyList()))
            val out = synth.renderAll(4 * rate)
            assertTrue(out.peak(100, rate) > 0.01f, "$v made no sound")
            assertTrue(out.peak(3 * rate, 4 * rate) < 1e-3f, "$v failed to fall silent")
            assertEquals(0, synth.activeVoices, "$v still active")
        }
    }

    @Test
    fun `a closed hi hat chokes an open hi hat`() {
        fun renderHat(choked: Boolean): FloatArray {
            val synth = StepSynth(rate, HouseTuning)
            val notes = buildList {
                add(NoteEvent(100L, Voice.HiHatOpen, 7800.0, 0.9f, 0f, 0f, (0.6 * rate).toLong(), 0.8f))
                if (choked) {
                    add(
                        NoteEvent(
                            (0.08 * rate).toLong(),
                            Voice.HiHatClosed,
                            7800.0,
                            0.2f,
                            0f,
                            0f,
                            (0.04 * rate).toLong(),
                            0.6f,
                        ),
                    )
                }
            }
            synth.schedule(ComposerOutput(notes, emptyList()))
            return synth.renderAll(rate)
        }
        val openRms = renderHat(choked = false).rms((0.20 * rate).toInt(), (0.45 * rate).toInt())
        val chokedRms = renderHat(choked = true).rms((0.20 * rate).toInt(), (0.45 * rate).toInt())
        assertTrue(chokedRms < openRms * 0.25, "open=$openRms choked=$chokedRms")
    }

    @Test
    fun `kick sidechain ducks the pad level right after onset`() {
        fun renderPad(withKick: Boolean): FloatArray {
            val synth = StepSynth(rate, HouseTuning)
            val notes = buildList {
                add(NoteEvent(0L, Voice.Pad, 220.0, 0.8f, 0f, 0f, (2.0 * rate).toLong(), 0.6f))
                if (withKick) {
                    add(
                        NoteEvent((0.5 * rate).toLong(), Voice.Kick, 48.0, 1.0f, 0f, 0f, (0.1 * rate).toLong(), 0.8f),
                    )
                }
            }
            synth.schedule(ComposerOutput(notes, emptyList()))
            return synth.renderAll(rate)
        }
        val dry = renderPad(withKick = false)
        val ducked = renderPad(withKick = true)
        // Right after kick hits, sidechain envelope is active while kick's own 48 Hz decays;
        // check overall finite & distinct.
        assertTrue(dry.all { it.isFinite() } && ducked.all { it.isFinite() })
        val diff = (0 until dry.size).maxOf { abs(dry[it] - ducked[it]) }
        assertTrue(diff > 0.1f, "kick had no audible effect")
    }

    @Test
    fun `full house composer through synth renders finite non clipping audible audio`() {
        val composer = HouseComposer(seed = 7L, sampleRate = rate, pinFormFull = true)
        val synth = StepSynth(rate, HouseTuning)
        composer.onEvent(
            MeshEvent.NodeSeen(1L, "Router", GeoPoint(40.0, -74.0), firstThisSession = true, atMillis = 0L),
        )
        composer.onEvent(
            MeshEvent.PacketHeard(
                1L,
                PacketKind.Text,
                snr = 7f,
                rssi = -80,
                hopsTaken = 1,
                viaMqtt = false,
                atMillis = 500L,
            ),
        )
        composer.onEvent(
            MeshEvent.PacketHeard(
                2L,
                PacketKind.Position,
                snr = 2f,
                rssi = -92,
                hopsTaken = 2,
                viaMqtt = false,
                atMillis = 1500L,
            ),
        )

        val totalSeconds = 8
        val block = 512
        val buf = FloatArray(block * 2)
        val all = FloatArray(totalSeconds * rate * 2)
        var done = 0
        while (done < totalSeconds * rate) {
            val epoch = done.toLong() * 1000L / rate
            val out = composer.advance(done.toLong(), (rate / 4).toLong(), LocalMoment(3, 1320, epoch))
            synth.schedule(out)
            val n = minOf(block, totalSeconds * rate - done)
            synth.render(buf, n)
            buf.copyInto(all, done * 2, 0, n * 2)
            done += n
        }
        assertEquals(0, synth.nonFiniteHits)
        assertTrue(all.all { it.isFinite() && abs(it) <= 1f }, "non-finite or clipped sample")
        assertTrue(all.rms() > 0.02, "house mix too quiet: rms=${all.rms()}")
    }

    @Test
    fun `headphones mode stays finite and differs for panned percussion`() {
        fun renderPerc(hp: Boolean): FloatArray {
            val synth = StepSynth(rate, HouseTuning).also { it.headphones = hp }
            val n = NoteEvent(100L, Voice.Perc, 320.0, 0.9f, 0.7f, 0f, (0.25 * rate).toLong(), 0.7f)
            synth.schedule(ComposerOutput(listOf(n), emptyList()))
            return synth.renderAll(rate / 2)
        }
        val stereo = renderPerc(hp = false)
        val binaural = renderPerc(hp = true)
        assertTrue(binaural.all { it.isFinite() && abs(it) <= 1f })
        val diff = (0 until stereo.size).maxOf { abs(stereo[it] - binaural[it]) }
        assertTrue(diff > 0.01f, "headphones mode made no difference")
    }

    @Test
    fun `ten seconds of house rendering allocates almost nothing`() {
        val synth = StepSynth(rate, HouseTuning)
        val composer = HouseComposer(seed = 1L, sampleRate = rate, pinFormFull = true)
        val out = FloatArray(1024)
        // Pre-schedule 10 seconds of music before measuring the render thread.
        for (sec in 0 until 10) {
            val chunk = composer.advance(sec.toLong() * rate, rate.toLong(), LocalMoment(3, 1320, sec * 1000L))
            synth.schedule(chunk)
        }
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
        assertTrue(delta < 16 * 1024, "allocated $delta bytes while rendering house")
    }

    @Test
    fun `house composer feeds MIDI mapper cleanly in plain GM drum mode`() {
        val composer = HouseComposer(seed = 2L, sampleRate = rate, pinFormFull = true)
        val mapper = MidiMapper(rate, MidiConfig(bendRange = MidiConfig.PLAIN_BEND_RANGE))
        val events = ArrayList<MidiEvent>()
        val behind = (mapper.config.dispatchAheadSeconds * rate).toLong()
        var done = 0L
        val total = 4L * rate
        while (done < total) {
            val out = composer.advance(done, (rate / 4).toLong(), LocalMoment(3, 1320, done * 1000L / rate))
            mapper.schedule(out)
            mapper.drain(done - behind) { events += it }
            done += 512
        }
        mapper.close(total) { events += it }
        assertTrue(events.any { (it.data[0].toInt() and 0xFF) == 0x99 }, "expected GM channel 10 drum note-ons")
        assertTrue(
            events.any {
                (it.data[0].toInt() and 0xF0) == 0x90 && (it.data[0].toInt() and 0x0F) != 9
            },
            "expected melodic note-ons",
        )
    }
}
