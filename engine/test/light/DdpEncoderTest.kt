package org.meshtastic.aether.light

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

// Expected bytes follow WLED's own DDP sender and receiver (wled00/udp.cpp, src/dependencies/e131/ESPAsyncE131.h):
// version 1 is 0x40, push 0x01, RGB 8-bit is type 0x0B, the display is destination 1, the offset counts bytes in 32
// bits and the length in 16, both most significant byte first, and a packet carries at most 1440 bytes.
class DdpEncoderTest {
    private fun packets(rgb: ByteArray, leds: Int, encoder: DdpEncoder = DdpEncoder()): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        encoder.encode(rgb, leds) { packet, length -> out += packet.copyOf(length) }
        return out
    }

    @Test
    fun `a short frame is one packet with the WLED header and push set`() {
        val rgb = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9)
        val only = packets(rgb, 3).single()
        assertContentEquals(byteArrayOf(0x41, 1, 0x0B, 1, 0, 0, 0, 0, 0, 9), only.copyOf(10))
        assertContentEquals(rgb, only.copyOfRange(10, only.size))
    }

    @Test
    fun `a frame over 480 LEDs splits at 1440 bytes with a byte offset and push only on the last`() {
        val rgb = ByteArray(500 * 3) { it.toByte() }
        val (first, second) = packets(rgb, 500)
        assertEquals(0x40, first[0].toInt())
        assertContentEquals(byteArrayOf(0, 0, 0, 0, 0x05, 0xA0.toByte()), first.copyOfRange(4, 10))
        assertEquals(10 + 1440, first.size)
        assertEquals(0x41, second[0].toInt())
        assertContentEquals(byteArrayOf(0, 0, 0x05, 0xA0.toByte(), 0, 60), second.copyOfRange(4, 10))
        assertEquals(rgb[1440], second[10])
    }

    @Test
    fun `the sequence number runs 1 to 15 and never sends 0`() {
        val encoder = DdpEncoder()
        val sequence = (1..16).map { packets(ByteArray(3), 1, encoder).single()[1].toInt() }
        assertEquals((1..15).toList() + 1, sequence)
    }
}
