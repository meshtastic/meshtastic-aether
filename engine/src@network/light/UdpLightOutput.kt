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
private const val RESOLVE_REFRESH_NANOS = 60_000_000_000L

actual fun lightsSupported(): Boolean = true

actual fun openLightOutput(target: LightTarget): LightOutput? = UdpLightOutput(target)

/**
 * DDP over UDP to [target], from a thread of its own: Android refuses the network on the main thread, and a host name
 * resolves there too. Only the newest frame is kept; one the thread has not taken yet is overwritten. A host that does
 * not resolve is retried every few seconds, a resolved one is looked up again every minute (a failed lookup keeps the
 * old address), and a failed send is logged once until a send succeeds and looks the host up again. Nothing is sent
 * once [close] returns, even from a lookup or a frame already under way.
 */
internal class UdpLightOutput(private val target: LightTarget) : LightOutput {
    override val name: String = target.toString()

    private val lock = ReentrantLock()
    private val ready = lock.newCondition()
    private var pending = ByteArray(0)
    private var pendingLeds = 0
    private var fresh = false

    @Volatile private var closed = false

    @Volatile override var state: LightState = LightState.Sending
        private set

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
    private val address = RefreshingAddress(target.host, ::resolve, System::nanoTime) {
        Log.i(TAG, "sending to $name (${it.hostAddress})")
    }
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
                val found = address.now()
                if (found == null && address.lookupFailed) state = LightState.NotFound
                val to = found?.takeUnless { closed } ?: continue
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

    private fun send(leds: Int, emit: (ByteArray, Int) -> Unit) {
        try {
            encoder.encode(frame, leds, emit)
            if (failing) Log.i(TAG, "sending to $name again")
            failing = false
            state = LightState.Sending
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
        state = LightState.CantSend
        // The controller may have a new address; look it up again after the usual wait.
        address.drop()
    }

    private fun resolve(host: String): InetAddress? = try {
        InetAddress.getByName(host)
    } catch (e: IOException) {
        Log.w(TAG, "couldn't find $name: ${e.message}")
        null
    }
}

/** Looks a host up when [now] finds a lookup due. */
internal fun interface HostLookup {
    /** The host's address, or null when it does not resolve. */
    fun find(host: String): InetAddress?
}

/** A monotonic clock in nanoseconds, a function interface so reading it boxes nothing on the send thread. */
internal fun interface NanoClock {
    fun nanos(): Long
}

/**
 * A host's address, looked up at once, again every [RESOLVE_REFRESH_NANOS] while it is held (UDP to a stale address
 * never fails, so only a refresh finds a moved controller), and every [RESOLVE_RETRY_NANOS] while it is not. A failed
 * refresh keeps the held address; [onChange] hears each address that differs from the last. Allocates nothing when no
 * lookup is due. Used from one thread.
 */
internal class RefreshingAddress(
    private val host: String,
    private val lookup: HostLookup,
    private val clock: NanoClock,
    private val onChange: (InetAddress) -> Unit,
) {
    private var address: InetAddress? = null
    private var looked = false
    private var lookedAt = 0L

    /** Whether the latest lookup found nothing. */
    var lookupFailed = false
        private set

    /** The address to send to, or null when there is none now. */
    fun now(): InetAddress? {
        val t = clock.nanos()
        val wait = if (address == null) RESOLVE_RETRY_NANOS else RESOLVE_REFRESH_NANOS
        if (!looked || t - lookedAt >= wait) {
            looked = true
            lookedAt = t
            val found = lookup.find(host)
            lookupFailed = found == null
            if (found != null && found != address) {
                address = found
                onChange(found)
            }
        }
        return address
    }

    /** Forgets the address, as after a failed send; the next lookup comes after the retry wait. */
    fun drop() {
        address = null
        looked = true
        lookedAt = clock.nanos()
    }
}
