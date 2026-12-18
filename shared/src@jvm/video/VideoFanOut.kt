package org.meshtastic.aether.video

import com.sun.net.httpserver.HttpExchange
import org.meshtastic.aether.log.Log
import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

private const val TAG = "video"
private const val HTTP_OK = 200
private const val HTTP_BAD_METHOD = 405
private const val HTTP_BUSY = 503
private const val POLL_MILLIS = 500L

/** Chunks a viewer may fall behind by, a few seconds of video, before it is dropped rather than held up. */
private const val QUEUE_CHUNKS = 256

/** Viewers at once: each costs the stream's whole bitrate, a few Mbit/s. */
internal const val MAX_VIEWERS = 4

/** The path the video is served at, beside the WAV at `/`. */
const val VIDEO_PATH = "/video"

private const val TS_PACKET = 188
private const val TS_SYNC = 0x47.toByte()
private const val BYTE_MASK = 0xFF
private const val PAT_PID = 0
private const val NO_PID = -1

// Offsets from a packet's start. Its header is 4 bytes; the second and third hold the PID, the fourth the adaptation
// flag; then the adaptation field's length and its flags, or for a table the pointer field (0 as ffmpeg writes it).
private const val PID_AT = 1
private const val FLAGS_AT = 3
private const val ADAPTATION_LENGTH_AT = 4
private const val ADAPTATION_FLAGS_AT = 5
private const val PID_HIGH_MASK = 0x1F
private const val ADAPTATION_BIT = 0x20
private const val RANDOM_ACCESS_BIT = 0x40

/** A PAT's first program: its PMT PID's two bytes. */
private const val PAT_PMT_PID_AT = 15

/** A PMT's section length, program info length and first stream entry; the section counts from after its length. */
private const val PMT_SECTION_LENGTH_AT = 6
private const val PMT_INFO_LENGTH_AT = 15
private const val PMT_STREAMS_AT = 17
private const val SECTION_START = 8
private const val CRC_BYTES = 4

/** A PMT stream entry: its type, its PID's two bytes, then its info length's two bytes and that many more. */
private const val STREAM_PID_AT = 1
private const val STREAM_INFO_LENGTH_AT = 3
private const val STREAM_ENTRY = 5
private const val LENGTH_HIGH_MASK = 0x0F
private const val H264_STREAM_TYPE = 0x1B

private fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and BYTE_MASK

/** The 13-bit PID in the two bytes at [at]. */
private fun pidAt(b: ByteArray, at: Int): Int = (u8(b, at) and PID_HIGH_MASK shl Byte.SIZE_BITS) or u8(b, at + 1)

/** The 12-bit length in the two bytes at [at]. */
private fun lengthAt(b: ByteArray, at: Int): Int = (u8(b, at) and LENGTH_HIGH_MASK shl Byte.SIZE_BITS) or u8(b, at + 1)

/** The PID of the H.264 stream a PMT packet at [at] lists, or [NO_PID]. */
internal fun h264Pid(b: ByteArray, at: Int): Int {
    val end = minOf(at + SECTION_START + lengthAt(b, at + PMT_SECTION_LENGTH_AT) - CRC_BYTES, at + TS_PACKET)
    var e = at + PMT_STREAMS_AT + lengthAt(b, at + PMT_INFO_LENGTH_AT)
    while (e + STREAM_ENTRY <= end) {
        if (u8(b, e) == H264_STREAM_TYPE) return pidAt(b, e + STREAM_PID_AT)
        e += STREAM_ENTRY + lengthAt(b, e + STREAM_INFO_LENGTH_AT)
    }
    return NO_PID
}

/** Whether the packet at [at] starts a keyframe: its adaptation field carries the random access flag. */
internal fun isRandomAccess(b: ByteArray, at: Int): Boolean =
    b[at] == TS_SYNC && u8(b, at + FLAGS_AT) and ADAPTATION_BIT != 0 && u8(b, at + ADAPTATION_LENGTH_AT) > 0 &&
        u8(b, at + ADAPTATION_FLAGS_AT) and RANDOM_ACCESS_BIT != 0

/**
 * Hands the encoder's MPEG-TS to every HTTP viewer: each has its own queue, and a viewer whose queue fills is dropped.
 * A viewer joins at the next keyframe, with the latest program tables ahead of it, so its player starts on a picture.
 */
class VideoFanOut {
    private class Viewer {
        val queue = ArrayBlockingQueue<ByteArray>(QUEUE_CHUNKS)

        @Volatile var dropped = false

        /** Waiting for a keyframe, so it starts on a picture instead of on undecodable slices. */
        var waiting = true
    }

    private val viewers = CopyOnWriteArrayList<Viewer>()

    /** The latest program tables, sent ahead of a new viewer's first keyframe: the PAT, then the PMT it names. */
    private val pat = ByteArray(TS_PACKET)
    private val pmt = ByteArray(TS_PACKET)
    private var pmtPid = NO_PID
    private var videoPid = NO_PID

    @Volatile private var closed = false

    /** Viewers connected now. */
    val viewerCount: Int get() = viewers.size

    /** The encoder's thread: [length] bytes of [chunk] to every viewer. Copies once, and only with a viewer. */
    fun offer(chunk: ByteArray, length: Int) {
        val keyAt = scan(chunk, length)
        if (viewers.isEmpty() || length <= 0) return
        val copy = chunk.copyOf(length)
        val start = if (keyAt >= 0 && videoPid != NO_PID) pat + pmt + copy.copyOfRange(keyAt, length) else null
        for (v in viewers) {
            val sent = when {
                !v.waiting -> v.queue.offer(copy)

                start == null -> true

                else -> {
                    v.waiting = false
                    v.queue.offer(start)
                }
            }
            if (!sent) drop(v)
        }
    }

    /** Keeps the latest PAT and PMT in [chunk], and returns where its first video keyframe starts, or -1. */
    private fun scan(chunk: ByteArray, length: Int): Int {
        var keyAt = -1
        var at = 0
        while (at + TS_PACKET <= length) {
            when (pidAt(chunk, at + PID_AT)) {
                PAT_PID -> {
                    chunk.copyInto(pat, 0, at, at + TS_PACKET)
                    pmtPid = pidAt(chunk, at + PAT_PMT_PID_AT)
                }

                pmtPid -> {
                    chunk.copyInto(pmt, 0, at, at + TS_PACKET)
                    videoPid = h264Pid(chunk, at)
                }

                videoPid -> if (keyAt < 0 && isRandomAccess(chunk, at)) keyAt = at

                else -> Unit
            }
            at += TS_PACKET
        }
        return keyAt
    }

    /** Serves one HTTP request: GET streams until the viewer leaves or falls behind, HEAD answers what GET would. */
    fun serve(exchange: HttpExchange) {
        exchange.use {
            when (it.requestMethod) {
                "HEAD" -> head(it)
                "GET" -> stream(it)
                else -> it.sendResponseHeaders(HTTP_BAD_METHOD, -1)
            }
        }
    }

    private fun head(exchange: HttpExchange) {
        if (viewers.size >= MAX_VIEWERS) return exchange.sendResponseHeaders(HTTP_BUSY, -1)
        headers(exchange)
        exchange.sendResponseHeaders(HTTP_OK, -1)
    }

    private fun headers(exchange: HttpExchange) {
        exchange.responseHeaders.add("Content-Type", "video/mp2t")
        exchange.responseHeaders.add("Cache-Control", "no-store")
    }

    private fun admit(): Viewer? = synchronized(viewers) {
        if (closed || viewers.size >= MAX_VIEWERS) null else Viewer().also { viewers += it }
    }

    private fun stream(exchange: HttpExchange) {
        val viewer = admit() ?: return exchange.sendResponseHeaders(HTTP_BUSY, -1)
        val who = exchange.remoteAddress
        try {
            headers(exchange)
            exchange.sendResponseHeaders(HTTP_OK, 0)
            val out = exchange.responseBody
            out.flush() // the headers now, so a player knows the stream is up before the first keyframe
            Log.i(TAG, "viewer $who connected; ${viewers.size} watching")
            while (!viewer.dropped && !closed) {
                val chunk = viewer.queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                out.write(chunk)
                out.flush()
            }
            if (viewer.dropped) Log.w(TAG, "viewer $who fell behind and was dropped")
        } catch (e: IOException) {
            Log.d(TAG, "viewer $who left: ${e.message}")
        } catch (e: InterruptedException) {
            Log.d(TAG, "viewer $who interrupted: ${e.message}")
        } finally {
            viewers -= viewer
            Log.i(TAG, "viewer $who disconnected; ${viewers.size} watching")
        }
    }

    /** Frees [viewer]'s place at once: its writer may sit blocked on a stalled socket long after it falls behind. */
    private fun drop(viewer: Viewer) {
        viewer.dropped = true
        viewers -= viewer
    }

    /** Ends every viewer's stream. */
    fun close() {
        closed = true
        viewers.forEach(::drop)
    }
}
