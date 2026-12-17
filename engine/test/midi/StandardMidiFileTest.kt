package org.meshtastic.aether.midi

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private fun hex(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

class StandardMidiFileTest {
    // The variable-length quantity table in the Standard MIDI Files 1.0 specification.
    @Test
    fun `variable-length quantities match the table in the specification`() {
        val table = mapOf(
            0x00L to hex(0x00), 0x40L to hex(0x40), 0x7FL to hex(0x7F), 0x80L to hex(0x81, 0x00),
            0x2000L to hex(0xC0, 0x00), 0x3FFFL to hex(0xFF, 0x7F), 0x4000L to hex(0x81, 0x80, 0x00),
            0x100000L to hex(0xC0, 0x80, 0x00), 0x1FFFFFL to hex(0xFF, 0xFF, 0x7F),
            0x200000L to hex(0x81, 0x80, 0x80, 0x00), 0x8000000L to hex(0xC0, 0x80, 0x80, 0x00),
            0xFFFFFFFL to hex(0xFF, 0xFF, 0xFF, 0x7F),
        )
        for ((v, bytes) in table) assertContentEquals(bytes, StandardMidiFile.varLength(v), "0x${v.toString(16)}")
        assertFailsWith<IllegalArgumentException> { StandardMidiFile.varLength(0x10000000L) }
    }

    // MThd, length 6, format 0, one track, 960 ticks per quarter; the track opens with a 120 bpm tempo (500,000 us per
    // quarter) and closes with the end-of-track meta event, and its length counts every byte between.
    @Test
    fun `a one-part file is format 0 with the tempo and timed events and end of track`() {
        val smf = StandardMidiFile(48_000, 1)
        smf.add(MidiEvent(-100, 0, hex(0xB0, 0x65, 0x00)))
        smf.add(MidiEvent(48_000, 0, hex(0x91, 60, 100)))
        smf.add(MidiEvent(48_000 + 25 * 200, 0, hex(0x81, 60, 64)))
        val body = hex(
            0x00, 0xFF, 0x51, 0x03, 0x07, 0xA1, 0x20,
            0x00, 0xB0, 0x65, 0x00,
            0x8F, 0x00, 0x91, 60, 100, // 1 s is 1920 ticks
            0x81, 0x48, 0x81, 60, 64, // 200 ticks
            0x00, 0xFF, 0x2F, 0x00,
        )
        val header = hex(0x4D, 0x54, 0x68, 0x64, 0, 0, 0, 6, 0, 0, 0, 1, 0x03, 0xC0)
        val expected = header + hex(0x4D, 0x54, 0x72, 0x6B, 0, 0, 0, body.size) + body
        assertContentEquals(expected, smf.bytes())
    }

    @Test
    fun `a two-part file is format 1 with a track per part and the tempo only in the first`() {
        val smf = StandardMidiFile(48_000, 2)
        smf.add(MidiEvent(0, 1, hex(0x92, 70, 90)))
        smf.add(MidiEvent(48_000, 0, hex(0x91, 60, 100)))
        val bytes = smf.bytes()
        assertContentEquals(hex(0, 1, 0, 2), bytes.copyOfRange(8, 12))
        val first = 14 + 8 + (7 + 5 + 4)
        assertContentEquals("MTrk".encodeToByteArray(), bytes.copyOfRange(first, first + 4))
        assertContentEquals(
            hex(0, 0, 0, 8, 0x00, 0x92, 70, 90, 0x00, 0xFF, 0x2F, 0x00),
            bytes.copyOfRange(first + 4, bytes.size),
        )
        assertEquals(first + 16, bytes.size)
    }

    // A genre's tempo re-times the file from its frame, so a DAW's bars fall on the genre's: at 112 bpm a beat is
    // 25,714 frames at 48 kHz, which must land on tick 960. Timing clock has no place in a file.
    @Test
    fun `a tempo meta event re-times the ticks after it and timing clock is left out`() {
        val smf = StandardMidiFile(48_000, 1)
        val micros = 535_714 // 60,000,000 / 112
        smf.add(MidiEvent(0, 0, hex(0xFF, 0x51, 0x03, micros shr 16, (micros shr 8) and 0xFF, micros and 0xFF)))
        smf.add(MidiEvent(0, 0, hex(0xF8)))
        smf.add(MidiEvent(25_714, 0, hex(0x91, 60, 100)))
        val bytes = smf.bytes()
        val track = bytes.copyOfRange(22, bytes.size)
        val tail = hex(0x00, 0xFF, 0x51, 0x03, 0x08, 0x2C, 0xA2, 0x87, 0x40, 0x91, 60, 100, 0x00, 0xFF, 0x2F, 0x00)
        assertContentEquals(tail, track.copyOfRange(track.size - tail.size, track.size))
        assertEquals(7 + tail.size, track.size)
    }
}
