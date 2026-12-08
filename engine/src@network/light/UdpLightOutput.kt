package org.meshtastic.aether.light

import org.meshtastic.aether.log.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import kotlin.concurrent.withLock

private const val TAG = "lights"
private const val CHANNELS = 3
private const val RESOLVE_RETRY_NANOS = 5_000_000_000L

actual fun lightsSupported(): Boolean = true

actual fun openLightOutput(target: LightTarget): LightOutput? = UdpLightOutput(target)

/**
 * DDP over UDP to [target], from a thread of its own: Android refuses the network on the main thread, and a host name
 * resolves there too. Only the newest frame is kept; one the thread has not taken yet is overwritten. A host that does
 * not resolve is retried every few seconds, and a failed send is logged once until a send succeeds and looks the host
 * up again. Nothing is sent once [close] returns, even from a lookup or a frame already under way.
 */
internal class UdpLightOutput(private val target: LightTarget) : LightOutput {
    override val name: String = target.toString()

    private val lock = ReentrantLock()
    private val ready = lock.newCondition()
    private var pending = ByteArray(0)
    private var pendingLeds = 0
    private var fresh = false

    @Volatile private var closed = false
    override fun show(rgb: ByteArray, leds: Int) {
        lock.withLock {
            val bytes = leds * CHANNELS
            if (pending.size < bytes) pending = ByteArray(bytes)
            rgb.copyInto(pending, 0, 0, bytes)
            pendingLeds = leds
            fresh = true
            ready.signal()
        }
    }

    // No join: close runs on the main thread, and the daemon thread may sit in a slow lookup; it ends on its own.
    override fun close() {
        closed = true
        lock.withLock { ready.signal() }
    }

    // The send thread's own state; only sendLoop and what it calls touch it.
    private val encoder = DdpEncoder()
    private val datagram = DatagramPacket(encoder.packet, 0)
    private var frame = ByteArray(0)
    private var address: InetAddress? = null

    /** When the last lookup or send failed, on the [System.nanoTime] clock; null looks the host up at once. */
    private var failedAt: Long? = null
    private var failing = false

    // Started last, once every field the send thread reads is set.
    init {
        Thread(::sendLoop, "aether-lights").apply {
            isDaemon = true
            start()
        }
    }

    private fun sendLoop() {
        val socket = try {
            DatagramSocket()
        } catch (e: IOException) {
            Log.w(TAG, "couldn't open a socket for $name", e)
            return
        }
        socket.use {
            val emit = { packet: ByteArray, length: Int ->
                if (!closed) {
                    datagram.setData(packet, 0, length)
                    socket.send(datagram)
                }
            }
            while (true) {
                val leds = takeFrame() ?: return
                // takeFrame ends the loop once closed, so a lookup that finishes after close sends nothing.
                val to = addressNow()?.takeUnless { closed } ?: continue
                datagram.address = to
                datagram.port = target.port
                send(leds, emit)
            }
        }
    }

    /** Waits for a frame and swaps it in, so show() fills the next while this one is sent; null once closed. */
    private fun takeFrame(): Int? = lock.withLock {
        while (!fresh && !closed) ready.await(1, TimeUnit.SECONDS)
        if (closed) return null
        fresh = false
        val taken = pending
        pending = frame
        frame = taken
        pendingLeds
    }

    /** The controller's address, resolving it at most every few seconds until it resolves. */
    private fun addressNow(): InetAddress? {
        val since = failedAt
        if (address == null && (since == null || System.nanoTime() - since >= RESOLVE_RETRY_NANOS)) {
            address = resolve()
            failedAt = if (address == null) System.nanoTime() else null
        }
        return address
    }

    private fun send(leds: Int, emit: (ByteArray, Int) -> Unit) {
        try {
            encoder.encode(frame, leds, emit)
            if (failing) Log.i(TAG, "sending to $name again")
            failing = false
        } catch (e: IOException) {
            sendFailed(e)
        } catch (e: SecurityException) {
            // Android 17 refuses a local socket without ACCESS_LOCAL_NETWORK; a later grant lets the retry through.
            sendFailed(e)
        }
    }

    private fun sendFailed(e: Exception) {
        if (!failing) Log.w(TAG, "couldn't send to $name: ${e.message}")
        failing = true
        // The controller may have a new address; look it up again after the usual wait.
        address = null
        failedAt = System.nanoTime()
    }

    private fun resolve(): InetAddress? = try {
        InetAddress.getByName(target.host).also { Log.i(TAG, "sending to $name (${it.hostAddress})") }
    } catch (e: IOException) {
        Log.w(TAG, "couldn't find $name: ${e.message}")
        null
    }
}
