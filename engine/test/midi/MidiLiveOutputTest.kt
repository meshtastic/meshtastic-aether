package org.meshtastic.aether.midi

import org.meshtastic.aether.audio.FrameTime
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SR = 48_000
private const val SECOND = 1_000_000_000L

/** The sink plays 250 ms behind what the engine rendered; frame f plays at 1 s + f / rate on the system clock. */
private const val BUFFER = SR / 4
private fun playsAt(frame: Long) = SECOND + frame * SECOND / SR

private fun bell(at: Double, hz: Double, seconds: Double) =
    NoteEvent((at * SR).toLong(), Voice.Bell, hz, 0.5f, 0f, 0.3f, (seconds * SR).toLong(), 0.5f, 1L)

class MidiLiveOutputTest {
    /** Ticks every 100 ms of rendering up to [until] seconds, anchoring on the frame the sink plays. */
    private fun pumpTo(
        live: MidiLiveOutput,
        from: Double,
        until: Double,
        port: FakeMidiOutput,
        deliver: Boolean = true,
    ) {
        var rendered = (from * SR).toLong()
        while (rendered <= (until * SR).toLong()) {
            val played = rendered - BUFFER
            live.pump(rendered, FrameTime(played, playsAt(played)))
            if (deliver) {
                port.now = playsAt(played)
                port.deliver()
            }
            rendered += SR / 10
        }
    }

    // A message sent when it is handed over, or stamped with the engine's rendered frame, sounds a buffer early; the
    // note-on must reach the port for the time the speaker plays its frame, its bend 50 ms before.
    @Test
    fun `a note goes to the port stamped for when the speaker plays its frame`() {
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        live.schedule(ComposerOutput(listOf(bell(2.0, 261.6255653005986 * 5 / 4, 1.0)), emptyList()))
        pumpTo(live, 0.0, 2.2, port, deliver = false)
        val on = port.stamped.single { (it.second[0].toInt() and 0xF0) == 0x90 }
        assertContentEquals(byteArrayOf(0x91.toByte(), 64, 64), on.second)
        assertEquals(playsAt(2L * SR), on.first)
        val bend = port.stamped.single { it.second[0] == 0xE1.toByte() && it.second[2].toInt() != 0x40 }
        assertEquals(playsAt(2L * SR - SR / 20), bend.first)
    }

    // The composer stamps notes at the frame it has rendered to, and the sink pulls in uneven blocks; placed up to
    // that frame, a note that arrives a tick later can sound before one already placed and is pushed late.
    @Test
    fun `notes stamped at the frame the engine has rendered to are never shifted or late`() {
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        var rendered = 0L
        var k = 0
        while (rendered < 30L * SR) {
            val now = rendered.toDouble() / SR
            live.schedule(
                ComposerOutput(
                    listOf(bell(now, 261.6255653005986 * (1 + k % 5 * 0.25), 0.3), bell(now + 0.35, 392.0, 0.3)),
                    emptyList(),
                ),
            )
            live.pump(rendered, FrameTime(rendered - BUFFER, playsAt(rendered - BUFFER)))
            rendered += SR / 40 + (k % 3) * SR / 40
            k++
        }
        live.close()
        assertEquals(0, live.stats.shifted)
        assertEquals(0, live.stats.late)
        assertTrue(live.stats.notes > 1000)
    }

    // The viewer's mute must silence the external synth too: a held pad would ring on, and new notes would keep
    // coming, with the built-in synth muted.
    @Test
    fun `muting ends every sounding note and sends none until unmuted at a scaled velocity`() {
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        var rendered = 0L
        var k = 0
        fun tick(gain: Float) {
            live.gain = gain
            val now = rendered.toDouble() / SR
            live.schedule(
                ComposerOutput(listOf(bell(now + 0.05, 261.6255653005986 * (1 + k % 4 * 0.25), 3.0)), emptyList()),
            )
            live.pump(rendered, FrameTime(rendered - BUFFER, playsAt(rendered - BUFFER)))
            port.now = playsAt(rendered - BUFFER)
            port.deliver()
            rendered += SR / 10
            k++
        }
        repeat(30) { tick(1f) }
        assertTrue(port.sounding.isNotEmpty(), "nothing was sounding before the mute")
        repeat(50) { tick(0f) }
        assertTrue(port.sounding.isEmpty(), "still sounding while muted: ${port.sounding}")
        val onsBefore = port.sent.count { (it.second[0].toInt() and 0xF0) == 0x90 }
        repeat(20) { tick(0f) }
        assertEquals(
            onsBefore,
            port.sent.count { (it.second[0].toInt() and 0xF0) == 0x90 },
            "a note went out while muted",
        )
        repeat(30) { tick(0.5f) }
        val velocities = port.sent.filter {
            (it.second[0].toInt() and 0xF0) == 0x90
        }.drop(onsBefore).map { it.second[2].toInt() }
        assertTrue(velocities.isNotEmpty(), "nothing played after unmuting")
        assertTrue(velocities.all { it == 32 }, "velocities after unmuting at half volume: $velocities")
    }

    // A texture the composer sent during a mute sets the layer level the first notes after unmuting play at; dropped
    // with the muted notes, they would play at the level from before the mute.
    @Test
    fun `a texture sent while muted sets the velocity after unmuting`() {
        fun texture(at: Double, bell: Float) = ControlEvent.SetTexture(
            (at * SR).toLong(),
            Texture(130.8, 0.5f, 0.5f, 0.3f, 0.2f, 0.2f, 0.1f, mapOf(Voice.Bell to bell)),
        )
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        var rendered = 0L
        fun tick(gain: Float, controls: List<ControlEvent> = emptyList()) {
            live.gain = gain
            val now = rendered.toDouble() / SR
            live.schedule(ComposerOutput(listOf(bell(now + 0.05, 261.6255653005986, 0.2)), controls))
            live.pump(rendered, FrameTime(rendered - BUFFER, playsAt(rendered - BUFFER)))
            port.now = playsAt(rendered - BUFFER)
            port.deliver()
            rendered += SR / 10
        }
        tick(1f, listOf(texture(0.0, 1f)))
        repeat(10) { tick(1f) }
        repeat(5) { tick(0f) }
        tick(0f, listOf(texture(rendered.toDouble() / SR, 0.5f)))
        repeat(5) { tick(0f) }
        val before = port.sent.count { (it.second[0].toInt() and 0xF0) == 0x90 }
        repeat(10) { tick(1f) }
        val after = port.sent.filter { (it.second[0].toInt() and 0xF0) == 0x90 }.drop(
            before,
        ).map { it.second[2].toInt() }
        assertTrue(after.isNotEmpty(), "nothing played after unmuting")
        assertTrue(after.all { it == 32 }, "velocities after unmuting: $after")
    }

    // A note-on the port's thread has not yet sent when the engine stops would go out after the close's note-offs and
    // hang on the receiver.
    @Test
    fun `closing drops what the port has not sent so nothing is left sounding`() {
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        val third = 261.6255653005986 * 5 / 4
        live.schedule(ComposerOutput(listOf(bell(1.0, third, 5.0), bell(2.4, third * 3 / 2, 5.0)), emptyList()))
        pumpTo(live, 0.0, 2.0, port)
        pumpTo(live, 2.1, 2.6, port, deliver = false)
        port.now = playsAt((2.45 * SR).toLong())
        live.close()
        assertTrue(port.closed)
        assertEquals(1, port.cancels)
        assertTrue(port.sounding.isEmpty(), "still sounding: ${port.sounding}")
        assertTrue(port.sent.any { (it.second[0].toInt() and 0xF0) == 0x90 }, "no note was ever sent")
    }

    // A port takes timing clock for a genre's tempo, but never a file's tempo meta event.
    @Test
    fun `a live port gets timing clock and no tempo meta event`() {
        val port = FakeMidiOutput()
        val live = MidiLiveOutput(port, SR)
        live.schedule(
            ComposerOutput(
                listOf(bell(1.0, 261.6255653005986, 0.5)),
                listOf(ControlEvent.SetTempo(SR.toLong(), 120.0)),
            ),
        )
        pumpTo(live, 0.0, 2.5, port, deliver = false)
        assertTrue(port.stamped.none { it.second[0] == 0xFF.toByte() })
        val clocks = port.stamped.filter { it.second.size == 1 && it.second[0] == 0xF8.toByte() }.map { it.first }
        assertTrue(clocks.size > 24, "only ${clocks.size} pulses")
        assertEquals(playsAt(SR.toLong()), clocks.first())
        live.close()
    }
}
