package org.meshtastic.aether.light

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UdpLightOutputTest {
    @Test
    fun `a shown frame reaches the controller's port as a DDP packet`() {
        DatagramSocket(0, InetAddress.getLoopbackAddress()).use { controller ->
            controller.soTimeout = 5_000
            val output = checkNotNull(openLightOutput(LightTarget("127.0.0.1", controller.localPort)))
            try {
                output.show(byteArrayOf(10, 20, 30, 40, 50, 60, 70), 2)
                val received = DatagramPacket(ByteArray(64), 64)
                controller.receive(received)
                val bytes = received.data.copyOf(received.length)
                assertEquals(10 + 6, bytes.size)
                assertEquals(0x41, bytes[0].toInt())
                assertContentEquals(byteArrayOf(10, 20, 30, 40, 50, 60), bytes.copyOfRange(10, 16))
            } finally {
                output.close()
            }
        }
    }

    @Test
    fun `a host that does not resolve reports not found`() {
        val output = checkNotNull(openLightOutput(LightTarget("no-such-host.invalid")))
        try {
            output.show(byteArrayOf(1, 2, 3), 1)
            val deadline = System.nanoTime() + 10_000_000_000L
            while (output.state != LightState.NotFound && System.nanoTime() < deadline) Thread.sleep(20)
            assertEquals(LightState.NotFound, output.state)
        } finally {
            output.close()
        }
    }
}

class RefreshingAddressTest {
    private val first = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
    private val second = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 2))
    private var now = 0L
    private var answer: InetAddress? = first
    private var lookups = 0
    private val changes = mutableListOf<InetAddress>()
    private val address = RefreshingAddress(
        "wled.local",
        {
            lookups++
            answer
        },
        { now },
        { changes += it },
    )

    private fun after(seconds: Long) {
        now += seconds * 1_000_000_000L
    }

    @Test
    fun `a controller that moves is found at the next minute`() {
        assertEquals(first, address.now())
        answer = second
        after(59)
        assertEquals(first, address.now())
        after(1)
        assertEquals(second, address.now())
        assertEquals(listOf(first, second), changes)
    }

    @Test
    fun `a lookup that fails at a refresh keeps the held address`() {
        assertEquals(first, address.now())
        answer = null
        after(60)
        assertEquals(first, address.now())
        assertTrue(address.lookupFailed)
        assertEquals(listOf(first), changes)
    }

    @Test
    fun `an unchanged address is not announced again`() {
        address.now()
        after(60)
        address.now()
        assertEquals(2, lookups)
        assertEquals(listOf(first), changes)
    }

    @Test
    fun `a host that does not resolve is looked up every five seconds`() {
        answer = null
        assertNull(address.now())
        after(4)
        assertNull(address.now())
        assertEquals(1, lookups)
        answer = first
        after(1)
        assertEquals(first, address.now())
        assertFalse(address.lookupFailed)
    }

    @Test
    fun `a dropped address is looked up again after five seconds`() {
        address.now()
        answer = second
        address.drop()
        assertNull(address.now())
        after(5)
        assertEquals(second, address.now())
    }
}
