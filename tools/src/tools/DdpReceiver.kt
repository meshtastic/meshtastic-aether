package org.meshtastic.aether.tools

import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

private const val HEADER_BYTES = 10
private const val TIMECODE_BYTES = 4
private const val CHANNELS = 3
private const val BYTE_MASK = 0xFF
private const val BYTE_BITS = 8
private const val FLAG_PUSH = 0x01
private const val FLAG_QUERY = 0x02
private const val FLAG_REPLY = 0x04
private const val FLAG_STORAGE = 0x08
private const val FLAG_TIMECODE = 0x10
private const val AT_FLAGS = 0
private const val AT_TYPE = 2
private const val TYPE_MASK = 0x3F
private const val TYPE_RGB24 = 0x0B
private const val NONE = Long.MIN_VALUE
private const val AT_DESTINATION = 3
private const val AT_OFFSET = 4
private const val OFFSET_BYTES = 4
private const val AT_LENGTH = 8
private const val LENGTH_BYTES = 2
private const val ID_CONTROL = 246
private const val ID_CONFIG = 250
private const val ID_STATUS = 251
private const val POLL_MILLIS = 100
private const val MAX_DATAGRAM = 65_535

/**
 * Reassembles DDP frames the way WLED's receiver does (wled00/e131.cpp, handleDDPPacket): each packet's data lands at
 * its byte offset in a buffer of [leds] RGB pixels, and the frame is shown, handed to [onFrame], when a packet carries
 * the push flag. Query and reply packets, control, config and status destinations, a stored (non-push) packet and one
 * shorter than its header claims are ignored; a timecode shifts the data by four bytes. Only RGB 8-bit (type 0x0B,
 * which is all Aether sends) is taken, and other types are counted in [unsupported]; data past the buffer is dropped.
 * The array [onFrame] gets is reused, so copy what must outlive it.
 */
class DdpFrameAssembler(val leds: Int, private val onFrame: (ByteArray) -> Unit) {
    private val pixels = ByteArray(leds * CHANNELS)
    private val packetCount = AtomicLong()
    private val frameCount = AtomicLong()
    private val skippedCount = AtomicLong()
    private val firstFrame = AtomicLong(NONE)

    /** Packets that fed a frame, shown or not yet. */
    val packets: Long get() = packetCount.get()

    /** Frames shown. */
    val frames: Long get() = frameCount.get()

    /** Packets of a data type other than RGB 8-bit. */
    val unsupported: Long get() = skippedCount.get()

    /** [System.nanoTime] when the first frame was shown, null before it. */
    val firstFrameNanos: Long? get() = firstFrame.get().takeIf { it != NONE }

    fun accept(buf: ByteArray, length: Int) {
        if (!readable(buf, length)) return
        val flags = buf[AT_FLAGS].toInt() and BYTE_MASK
        if (buf[AT_TYPE].toInt() and TYPE_MASK != TYPE_RGB24) {
            skippedCount.incrementAndGet()
            return
        }
        val data = HEADER_BYTES + if (flags and FLAG_TIMECODE != 0) TIMECODE_BYTES else 0
        val size = bigEndian(buf, AT_LENGTH, LENGTH_BYTES).toInt()
        if (length >= data + size) store(buf, flags, data, size)
    }

    private fun store(buf: ByteArray, flags: Int, data: Int, size: Int) {
        val offset = bigEndian(buf, AT_OFFSET, OFFSET_BYTES)
        packetCount.incrementAndGet()
        val room = pixels.size - offset
        if (room > 0) buf.copyInto(pixels, offset.toInt(), data, data + minOf(size.toLong(), room).toInt())
        if (flags and FLAG_PUSH != 0) {
            frameCount.incrementAndGet()
            firstFrame.compareAndSet(NONE, System.nanoTime())
            onFrame(pixels)
        }
    }

    private fun readable(buf: ByteArray, length: Int): Boolean {
        if (length < HEADER_BYTES) return false
        val flags = buf[AT_FLAGS].toInt() and BYTE_MASK
        val destination = buf[AT_DESTINATION].toInt() and BYTE_MASK
        return destination != ID_CONTROL && destination != ID_STATUS && destination != ID_CONFIG &&
            flags and (FLAG_QUERY or FLAG_REPLY) == 0 &&
            (flags and FLAG_PUSH != 0 || flags and FLAG_STORAGE == 0)
    }

    private fun bigEndian(buf: ByteArray, at: Int, bytes: Int): Long {
        var v = 0L
        for (i in 0 until bytes) v = (v shl BYTE_BITS) or (buf[at + i].toLong() and BYTE_MASK.toLong())
        return v
    }
}

/** A UDP socket on [port] (0 for any free one) feeding every datagram to [assembler] on its own thread. */
class DdpListener(port: Int, private val assembler: DdpFrameAssembler) : Closeable {
    private val socket = DatagramSocket(port).apply { soTimeout = POLL_MILLIS }

    @Volatile private var open = true
    private val thread = Thread(::run, "aether-ddp-listener").apply {
        isDaemon = true
        start()
    }

    /** The port actually bound. */
    val port: Int get() = socket.localPort

    private fun run() {
        val buf = ByteArray(MAX_DATAGRAM)
        val datagram = DatagramPacket(buf, buf.size)
        while (open) {
            try {
                datagram.length = buf.size
                socket.receive(datagram)
                assembler.accept(buf, datagram.length)
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: SocketException) {
                return
            }
        }
    }

    override fun close() {
        open = false
        socket.close()
        thread.join()
    }
}
