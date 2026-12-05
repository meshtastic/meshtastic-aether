package org.meshtastic.aether.light

private const val FLAGS_VERSION_1 = 0x40
private const val FLAG_PUSH = 0x01
private const val TYPE_RGB24 = 0x0B
private const val ID_DISPLAY = 1
private const val SEQUENCE_MAX = 15
private const val BYTE_MASK = 0xFF
private const val BYTE_BITS = 8
private const val CHANNELS = 3
private const val AT_FLAGS = 0
private const val AT_SEQUENCE = 1
private const val AT_TYPE = 2
private const val AT_DESTINATION = 3
private const val AT_OFFSET = 4
private const val OFFSET_BYTES = 4
private const val AT_LENGTH = 8
private const val LENGTH_BYTES = 2

/**
 * One frame of RGB pixels as DDP packets, the way WLED's own DDP sender writes them: a 10-byte header (version 1 flags,
 * a sequence number 1..15, the RGB 8-bit type, the display destination, then the data's byte offset in 32 bits and its
 * length in 16, both most significant byte first) before up to 1440 bytes of data, with push set on the frame's last
 * packet only. Allocates nothing per frame.
 */
class DdpEncoder {
    /** The packet [encode] hands out, overwritten for the next one. */
    val packet = ByteArray(HEADER_BYTES + MAX_DATA_BYTES)
    private var sequence = 0

    /** Hands [emit] each packet of the first [leds] pixels of [rgb] in turn, with its length in [packet]. */
    fun encode(rgb: ByteArray, leds: Int, emit: (ByteArray, Int) -> Unit) {
        val total = leds * CHANNELS
        var offset = 0
        do {
            val length = minOf(MAX_DATA_BYTES, total - offset)
            val last = offset + length >= total
            sequence = sequence % SEQUENCE_MAX + 1
            packet[AT_FLAGS] = (FLAGS_VERSION_1 or if (last) FLAG_PUSH else 0).toByte()
            packet[AT_SEQUENCE] = sequence.toByte()
            packet[AT_TYPE] = TYPE_RGB24.toByte()
            packet[AT_DESTINATION] = ID_DISPLAY.toByte()
            putBigEndian(AT_OFFSET, OFFSET_BYTES, offset)
            putBigEndian(AT_LENGTH, LENGTH_BYTES, length)
            rgb.copyInto(packet, HEADER_BYTES, offset, offset + length)
            emit(packet, HEADER_BYTES + length)
            offset += length
        } while (offset < total)
    }

    private fun putBigEndian(at: Int, bytes: Int, value: Int) {
        for (i in 0 until bytes) packet[at + i] = (value ushr (BYTE_BITS * (bytes - 1 - i)) and BYTE_MASK).toByte()
    }

    companion object {
        const val HEADER_BYTES = 10
        const val MAX_DATA_BYTES = 1440
        const val PIXELS_PER_PACKET = MAX_DATA_BYTES / CHANNELS
    }
}
