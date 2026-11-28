package org.meshtastic.aether.ui

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.meshtastic.aether.mesh.BrokerState
import org.meshtastic.sdk.MeshtasticException
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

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
}
