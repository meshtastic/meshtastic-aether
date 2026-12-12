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
}
