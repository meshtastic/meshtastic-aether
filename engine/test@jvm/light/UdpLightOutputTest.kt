package org.meshtastic.aether.light

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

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
}
