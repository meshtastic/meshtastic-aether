package org.meshtastic.aether.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.meshtastic.aether.mesh.BrokerState
import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.ReasonCode
import org.meshtastic.sdk.MeshtasticException
import java.io.DataInputStream
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MqttLinkTest {
    // Regression: the engine retries only MeshtasticException, so a raw MQTT error would stop input for good.
    @Test
    fun `a broker that refuses the connection fails as a transport error the engine retries`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val link = MqttLink(LinkChoice.Mqtt("127.0.0.1:$port"))
        assertEquals(BrokerState.Disconnected, link.state.first())
        assertFailsWith<MeshtasticException.Transport> { link.connect() }
        link.disconnect()
    }

    // A broker drops the older of two clients that share an id, so two installs must never send the same one.
    @Test
    fun `two links connect with different client ids`() = runBlocking {
        val first = clientIdSent(MqttLink(LinkChoice.Mqtt("127.0.0.1:${broker.localPort}")))
        val second = clientIdSent(MqttLink(LinkChoice.Mqtt("127.0.0.1:${broker.localPort}")))
        assertTrue(first.startsWith("aether-"), first)
        assertNotEquals(first, second)
    }

    @Test
    fun `a broker's reason for a drop is named in the log`() {
        val takenOver = MqttException.ConnectionLost(ReasonCode.SESSION_TAKEN_OVER, "Session taken over", null)
        assertEquals("SESSION_TAKEN_OVER (0x8e) Session taken over", dropReason(takenOver))
        assertEquals("no reason given", dropReason(null))
    }

    private val broker = ServerSocket(0)

    @AfterTest
    fun closeBroker() = broker.close()

    /** The client id in the first CONNECT [link] sends to [broker], which never answers. */
    private suspend fun CoroutineScope.clientIdSent(link: MqttLink): String {
        val attempt = launch(Dispatchers.IO) { val _ = runCatching { link.connect() } }
        return broker.accept().use { socket ->
            val input = DataInputStream(socket.getInputStream())
            input.readUnsignedByte() // CONNECT
            var length = 0
            var shift = 0
            do {
                val b = input.readUnsignedByte()
                length = length or ((b and 0x7f) shl shift)
                shift += 7
            } while (b >= 0x80)
            val body = ByteArray(length).also(input::readFully)
            clientId(body)
        }.also {
            attempt.cancel()
            link.disconnect()
        }
    }
}

/** The client id in a CONNECT body: after the protocol name, level, flags, keep-alive and, for MQTT 5, properties. */
private fun clientId(body: ByteArray): String {
    var i = 2 + ((body[0].toInt() and 0xff) shl 8 or (body[1].toInt() and 0xff))
    val level = body[i].toInt()
    i += 4
    if (level == 5) {
        var props = 0
        var shift = 0
        do {
            val b = body[i++].toInt() and 0xff
            props = props or ((b and 0x7f) shl shift)
            shift += 7
        } while (b >= 0x80)
        i += props
    }
    val n = (body[i].toInt() and 0xff) shl 8 or (body[i + 1].toInt() and 0xff)
    return body.decodeToString(i + 2, i + 2 + n)
}
