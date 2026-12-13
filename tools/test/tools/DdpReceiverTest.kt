package org.meshtastic.aether.tools

import org.meshtastic.aether.light.DdpEncoder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

// Expected behavior follows WLED's receiver (wled00/e131.cpp, handleDDPPacket): data lands at its byte offset, the
// frame shows on the push flag, and query packets are ignored. The wire bytes are the DdpEncoder contract.
class DdpReceiverTest {
    private val leds = 500
    private val rgb = ByteArray(leds * 3) { (it * 7 + it / 251).toByte() }

    private fun packets(): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        DdpEncoder().encode(rgb, leds) { packet, length -> out += packet.copyOf(length) }
        return out
    }

    private class Shown {
        val frames = ArrayList<ByteArray>()
        val assembler = DdpFrameAssembler(500) { frames += it.copyOf() }
    }

    @Test
    fun `a frame of more LEDs than one packet holds reassembles byte exact`() {
        val sent = packets()
        assertEquals(2, sent.size)
        val shown = Shown()
        sent.forEach { shown.assembler.accept(it, it.size) }
        assertContentEquals(rgb, shown.frames.single())
        assertEquals(2L, shown.assembler.packets)
    }

    @Test
    fun `a packet lands at its byte offset not at the start`() {
        val (_, second) = packets()
        val shown = Shown()
        shown.assembler.accept(second, second.size)
        val frame = shown.frames.single()
        assertContentEquals(rgb.copyOfRange(1440, rgb.size), frame.copyOfRange(1440, rgb.size))
        assertContentEquals(ByteArray(1440), frame.copyOf(1440))
    }

    @Test
    fun `a frame without its push packet is not shown`() {
        val (first, second) = packets()
        val shown = Shown()
        shown.assembler.accept(first, first.size)
        assertEquals(0, shown.frames.size)
        shown.assembler.accept(second, second.size)
        assertEquals(1, shown.frames.size)
    }

    @Test
    fun `a query packet never shows a frame`() {
        val (_, second) = packets()
        val query = second.copyOf()
        query[0] = (query[0].toInt() or 0x02).toByte()
        val shown = Shown()
        shown.assembler.accept(query, query.size)
        assertEquals(0, shown.frames.size)
    }

    // A hand-built packet: the DDP header is flags, sequence, type, destination, 32-bit byte offset, 16-bit length.
    private fun packet(
        data: ByteArray,
        flags: Int = 0x41,
        offset: Long = 0,
        claimed: Int = data.size,
    ): ByteArray {
        val head = ByteArray(10)
        head[0] = flags.toByte()
        head[1] = 1
        head[2] = 0x0B
        head[3] = 1
        for (i in 0 until 4) head[4 + i] = (offset shr (8 * (3 - i))).toByte()
        head[8] = (claimed shr 8).toByte()
        head[9] = claimed.toByte()
        return head + (if (flags and 0x10 != 0) ByteArray(4) { 0x77 } else ByteArray(0)) + data
    }

    private fun Shown.accept(p: ByteArray, length: Int = p.size) = assembler.accept(p, length)

    @Test
    fun `a datagram under a header long shows nothing`() {
        val shown = Shown()
        shown.accept(ByteArray(9) { 0x41 })
        shown.accept(ByteArray(2), 2)
        assertEquals(0, shown.frames.size)
        assertEquals(0L, shown.assembler.packets)
    }

    @Test
    fun `a length longer than the datagram is ignored`() {
        val shown = Shown()
        shown.accept(packet(ByteArray(30) { 9 }, claimed = 60))
        assertEquals(0, shown.frames.size)
        assertEquals(0L, shown.assembler.packets)
    }

    @Test
    fun `data at or past the end of the buffer is dropped and a straddling packet is clipped`() {
        val shown = Shown()
        shown.accept(packet(byteArrayOf(1, 2, 3), offset = 1500))
        shown.accept(packet(byteArrayOf(1, 2, 3), offset = 0xFFFF_FFFFL))
        assertContentEquals(ByteArray(1500), shown.frames.last())
        shown.accept(packet(byteArrayOf(1, 2, 3, 4, 5, 6), offset = 1497))
        assertContentEquals(byteArrayOf(1, 2, 3), shown.frames.last().copyOfRange(1497, 1500))
    }

    @Test
    fun `a timecode shifts the data by four bytes`() {
        val shown = Shown()
        shown.accept(packet(byteArrayOf(5, 6, 7), flags = 0x51))
        assertContentEquals(byteArrayOf(5, 6, 7), shown.frames.single().copyOf(3))
    }

    @Test
    fun `a data type other than RGB 8 bit is counted and not drawn`() {
        val shown = Shown()
        shown.accept(packet(byteArrayOf(5, 6, 7)).also { it[2] = 0x1B })
        assertEquals(0, shown.frames.size)
        assertEquals(1L, shown.assembler.unsupported)
    }

    @Test
    fun `control config and status destinations are ignored`() {
        val shown = Shown()
        for (id in listOf(246, 250, 251)) shown.accept(packet(byteArrayOf(5, 6, 7)).also { it[3] = id.toByte() })
        assertEquals(0, shown.frames.size)
    }
}
