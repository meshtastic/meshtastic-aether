package org.meshtastic.aether.ui

import org.meshtastic.mqtt.MqttEndpoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MqttEntryTest {
    // The firmware connects to a bare host on 1883 without TLS; tls:// asks for 8883.
    @Test
    fun `a bare host is TCP on 1883 and schemes pick TLS or WebSocket`() {
        assertEquals(MqttEndpoint.Tcp("mqtt.meshtastic.org", 1883, tls = false), mqttEndpoint("mqtt.meshtastic.org"))
        assertEquals(MqttEndpoint.Tcp("10.0.0.2", 1884, tls = false), mqttEndpoint(" 10.0.0.2:1884 "))
        assertEquals(
            MqttEndpoint.Tcp("mqtt.meshtastic.org", 8883, tls = true),
            mqttEndpoint("tls://mqtt.meshtastic.org"),
        )
        assertEquals(MqttEndpoint.WebSocket("wss://b.example/mqtt"), mqttEndpoint("wss://b.example/mqtt"))
    }

    @Test
    fun `a broker address is checked before Connect is offered`() {
        assertNull(mqttBrokerError("mqtt.meshtastic.org", browser = false))
        assertEquals(MQTT_BLANK_ERROR, mqttBrokerError(" ", browser = false))
        assertEquals(MQTT_SCHEME_ERROR, mqttBrokerError("http://x", browser = false))
        assertEquals(MQTT_SCHEME_ERROR, mqttBrokerError("host:port", browser = false))
        assertEquals(MQTT_SCHEME_ERROR, mqttBrokerError("wss:///mqtt", browser = false))
    }

    // Regression: a page cannot open raw sockets, so a TCP broker in the browser would only ever fail to connect.
    @Test
    fun `the browser takes only WebSocket brokers`() {
        assertEquals(MQTT_BROWSER_ERROR, mqttBrokerError("mqtt.meshtastic.org", browser = true))
        assertNull(mqttBrokerError("wss://b.example/mqtt", browser = true))
    }

    @Test
    fun `the fields read as a link once broker root and PSK are valid`() {
        assertEquals(
            LinkChoice.Mqtt("mqtt.meshtastic.org", "msh/US", "meshdev", "large4cats", ""),
            MqttEntry().link(),
        )
        assertEquals("msh/US", MqttEntry(rootTopic = " msh/US/# ").link()?.rootTopic)
        assertNull(MqttEntry(rootTopic = "/").link())
        assertNull(MqttEntry(psk = "%%").link())
        assertEquals(Transport.Mqtt, MqttEntry().link()?.transport())
    }

    @Test
    fun `the native apps prefill the public broker and the browser starts blank`() {
        assertEquals("mqtt.meshtastic.org", mqttEntry(null, browser = false).broker)
        assertEquals("", mqttEntry(null, browser = true).broker)
        val saved = LinkChoice.Mqtt("wss://b.example/mqtt", "msh/EU_868", "u", "p", "AQ==")
        assertEquals(saved, mqttEntry(saved, browser = true).link())
    }

    // A # inside the root makes an invalid filter, which the broker would refuse only after connecting.
    @Test
    fun `a root topic with a wildcard inside is refused but a trailing one is dropped`() {
        assertEquals(MQTT_WILDCARD_ERROR, MqttEntry(rootTopic = "msh/US/#/x").rootError)
        assertEquals(MQTT_WILDCARD_ERROR, MqttEntry(rootTopic = "msh/+/CA").rootError)
        assertNull(MqttEntry(rootTopic = "msh/US/#").rootError)
    }
}
