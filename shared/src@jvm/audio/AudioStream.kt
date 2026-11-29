package org.meshtastic.aether.audio

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.meshtastic.aether.log.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport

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
private const val POLL_NANOS = 50_000_000L
private const val STOP_SECONDS = 1
private const val IDLE_THREAD_SECONDS = 60L

/** About two seconds of blocks: a listener further behind than this is dropped rather than held up. */
private const val QUEUE_BLOCKS = 192

/** Listeners at once; each costs about 1.5 Mbit/s at 48 kHz. */
private const val MAX_LISTENERS = 16

/** Extra worker threads beyond active listeners so HEAD/503 rejections do not queue behind streaming sockets. */
private const val EXTRA_WORKERS = 4
private const val MAX_PENDING_REQUESTS = 32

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
    /** SPSC ring owned by one HTTP listener: producer writes [tail] only while unconsumed slots < [QUEUE_BLOCKS]. */
    private class Listener {
        val slots = Array(QUEUE_BLOCKS) { ByteArray(PUMP_BLOCK_FRAMES * BYTES_PER_FRAME) }
        val sizes = IntArray(QUEUE_BLOCKS)
        val head = AtomicLong(0L)
        val tail = AtomicLong(0L)

        @Volatile var reader: Thread? = null

        @Volatile var dropped = false

        fun offer(src: ByteArray, length: Int) {
            val t = tail.get()
            if (t - head.get() >= QUEUE_BLOCKS) {
                dropped = true
                LockSupport.unpark(reader)
                return
            }
            val slot = (t % QUEUE_BLOCKS).toInt()
            System.arraycopy(src, 0, slots[slot], 0, length)
            sizes[slot] = length
            tail.lazySet(t + 1)
            LockSupport.unpark(reader)
        }
    }

    private val admissionLock = Any()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val encoded = ByteArray(PUMP_BLOCK_FRAMES * BYTES_PER_FRAME)
    private val header = wavStreamHeader(sampleRate)
    private val executor: ExecutorService = ThreadPoolExecutor(
        0,
        MAX_LISTENERS + EXTRA_WORKERS,
        IDLE_THREAD_SECONDS,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(MAX_PENDING_REQUESTS),
        { r -> Thread(r, "aether-stream").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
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
        val n = minOf(frames, PUMP_BLOCK_FRAMES)
        val byteCount = n * BYTES_PER_FRAME
        for (i in 0 until n * 2) {
            val s = BlockPump.toPcm16(block[i]).toInt()
            encoded[2 * i] = s.toByte()
            encoded[2 * i + 1] = (s shr Byte.SIZE_BITS).toByte()
        }
        for (l in listeners) l.offer(encoded, byteCount)
    }

    private fun serve(exchange: HttpExchange) {
        exchange.use {
            when (it.requestMethod) {
                "HEAD" -> serveHead(it)
                "GET" -> stream(it)
                else -> it.sendResponseHeaders(HTTP_BAD_METHOD, -1)
            }
        }
    }

    private fun serveHead(exchange: HttpExchange) {
        if (listeners.size >= MAX_LISTENERS) {
            exchange.sendResponseHeaders(HTTP_BUSY, -1)
        } else {
            exchange.responseHeaders.add("Content-Type", "audio/wav")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(HTTP_OK, -1)
        }
    }

    private fun admitListener(): Listener? = synchronized(admissionLock) {
        if (listeners.size >= MAX_LISTENERS) {
            null
        } else {
            Listener().also {
                it.reader = Thread.currentThread()
                listeners += it
            }
        }
    }

    private fun stream(exchange: HttpExchange) {
        val listener = admitListener()
        if (listener == null) {
            exchange.sendResponseHeaders(HTTP_BUSY, -1)
            return
        }
        try {
            exchange.responseHeaders.add("Content-Type", "audio/wav")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(HTTP_OK, 0)
            val out = exchange.responseBody
            Log.i(TAG, "listener ${exchange.remoteAddress} connected; ${listeners.size} listening")
            out.write(header)
            while (!listener.dropped) {
                val h = listener.head.get()
                if (h == listener.tail.get()) {
                    LockSupport.parkNanos(POLL_NANOS)
                    continue
                }
                val slot = (h % QUEUE_BLOCKS).toInt()
                out.write(listener.slots[slot], 0, listener.sizes[slot])
                listener.head.lazySet(h + 1)
            }
            Log.w(TAG, "listener ${exchange.remoteAddress} fell behind and was dropped")
        } catch (e: IOException) {
            Log.d(TAG, "listener ${exchange.remoteAddress} left: ${e.message}")
        } finally {
            synchronized(admissionLock) { listeners -= listener }
            Log.i(TAG, "listener ${exchange.remoteAddress} disconnected; ${listeners.size} listening")
        }
    }

    override fun close() {
        listeners.forEach {
            it.dropped = true
            LockSupport.unpark(it.reader)
        }
        server.stop(STOP_SECONDS)
        executor.shutdownNow()
    }
}
