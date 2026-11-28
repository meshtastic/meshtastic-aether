package org.meshtastic.aether.audio

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.meshtastic.aether.log.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "stream"
private const val BYTES_PER_FRAME = 4
private const val WAV_HEADER_BYTES = 44
private const val UNKNOWN_LENGTH = -1 // 0xFFFFFFFF: a stream with no end
private const val INT_BYTES = 4
private const val SHORT_BYTES = 2
private const val FMT_CHUNK_BYTES = 16
private const val FORMAT_PCM = 1
private const val CHANNELS = 2
private const val BITS = 16
private const val HTTP_OK = 200
private const val HTTP_BAD_METHOD = 405
private const val HTTP_BUSY = 503
private const val POLL_MILLIS = 500L
private const val STOP_SECONDS = 1

/** About two seconds of blocks: a listener further behind than this is dropped rather than held up. */
private const val QUEUE_BLOCKS = 192

/** Listeners at once; each costs about 1.5 Mbit/s at 48 kHz. */
private const val MAX_LISTENERS = 16

/**
 * The 44-byte header of a 16-bit stereo PCM WAV at [sampleRate] with no length: the RIFF and data sizes are
 * 0xFFFFFFFF, which players read as a stream that goes on.
 */
fun wavStreamHeader(sampleRate: Int): ByteArray {
    val b = ByteArray(WAV_HEADER_BYTES)
    var at = 0
    fun text(s: String) = s.forEach { b[at++] = it.code.toByte() }
    fun int(v: Int, bytes: Int) = repeat(bytes) { i -> b[at++] = (v shr (Byte.SIZE_BITS * i)).toByte() }
    text("RIFF")
    int(UNKNOWN_LENGTH, INT_BYTES)
    text("WAVE")
    text("fmt ")
    int(FMT_CHUNK_BYTES, INT_BYTES)
    int(FORMAT_PCM, SHORT_BYTES)
    int(CHANNELS, SHORT_BYTES)
    int(sampleRate, INT_BYTES)
    int(sampleRate * BYTES_PER_FRAME, INT_BYTES)
    int(BYTES_PER_FRAME, SHORT_BYTES)
    int(BITS, SHORT_BYTES)
    text("data")
    int(UNKNOWN_LENGTH, INT_BYTES)
    return b
}

/**
 * Serves the music over HTTP on [port], on every interface, as an endless 16-bit stereo WAV that VLC, mpv, ffplay and
 * most browsers play. [offer] takes each rendered block on the sink's thread and allocates nothing: blocks go into a
 * ring that outlasts every listener's queue, and a listener whose queue fills is dropped. With no listener it does no
 * work.
 */
class AudioStreamServer(port: Int, private val sampleRate: Int) : AutoCloseable {
    private class Listener {
        val queue = ArrayBlockingQueue<ByteArray>(QUEUE_BLOCKS)

        @Volatile var dropped = false
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val ring = Array(QUEUE_BLOCKS + 2) { ByteArray(PUMP_BLOCK_FRAMES * BYTES_PER_FRAME) }
    private var next = 0
    private val header = wavStreamHeader(sampleRate)
    private val executor: ExecutorService = Executors.newCachedThreadPool { r ->
        Thread(r, "aether-stream").apply { isDaemon = true }
    }
    private val server = HttpServer.create(InetSocketAddress(port), 0).apply {
        createContext("/", ::serve)
        executor = this@AudioStreamServer.executor
        start()
    }

    /** The port it listens on: the one asked for, or the one the system picked for port 0. */
    val port: Int get() = server.address.port

    /** The sink's thread: hands [frames] interleaved stereo frames of [block] to every listener. */
    fun offer(block: FloatArray, frames: Int) {
        if (listeners.isEmpty()) return
        val bytes = ring[next]
        next = (next + 1) % ring.size
        val n = minOf(frames, PUMP_BLOCK_FRAMES)
        for (i in 0 until n * 2) {
            val s = BlockPump.toPcm16(block[i]).toInt()
            bytes[2 * i] = s.toByte()
            bytes[2 * i + 1] = (s shr Byte.SIZE_BITS).toByte()
        }
        for (l in listeners) if (!l.queue.offer(bytes)) l.dropped = true
    }

    private fun serve(exchange: HttpExchange) {
        exchange.use {
            when {
                it.requestMethod != "GET" && it.requestMethod != "HEAD" -> it.sendResponseHeaders(HTTP_BAD_METHOD, -1)
                listeners.size >= MAX_LISTENERS -> it.sendResponseHeaders(HTTP_BUSY, -1)
                else -> stream(it)
            }
        }
    }

    private fun stream(exchange: HttpExchange) {
        exchange.responseHeaders.add("Content-Type", "audio/wav")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        if (exchange.requestMethod == "HEAD") {
            exchange.sendResponseHeaders(HTTP_OK, -1)
            return
        }
        exchange.sendResponseHeaders(HTTP_OK, 0)
        val listener = Listener()
        val out = exchange.responseBody
        listeners += listener
        Log.i(TAG, "listener ${exchange.remoteAddress} connected; ${listeners.size} listening")
        try {
            out.write(header)
            while (!listener.dropped) {
                val bytes = listener.queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS) ?: continue
                out.write(bytes)
            }
            Log.w(TAG, "listener ${exchange.remoteAddress} fell behind and was dropped")
        } catch (e: IOException) {
            Log.d(TAG, "listener ${exchange.remoteAddress} left: ${e.message}")
        } finally {
            listeners -= listener
            Log.i(TAG, "listener ${exchange.remoteAddress} disconnected; ${listeners.size} listening")
        }
    }

    override fun close() {
        listeners.forEach { it.dropped = true }
        server.stop(STOP_SECONDS)
        executor.shutdownNow()
    }
}
