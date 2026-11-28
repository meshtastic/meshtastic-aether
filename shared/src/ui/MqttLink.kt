package org.meshtastic.aether.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.io.bytestring.encodeToByteString
import org.meshtastic.aether.mesh.BrokerState
import org.meshtastic.aether.mesh.ChannelKeys
import org.meshtastic.aether.mesh.MqttFeed
import org.meshtastic.aether.mesh.MqttFrame
import org.meshtastic.aether.mesh.MqttMeshSource
import org.meshtastic.aether.mesh.mqttSubscriptions
import org.meshtastic.aether.mqttTransports
import org.meshtastic.mqtt.ConnectionState
import org.meshtastic.mqtt.MqttClient
import org.meshtastic.mqtt.MqttEndpoint
import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.QoS
import org.meshtastic.sdk.MeshtasticException
import kotlin.random.Random

/** The schemes a broker address may start with; a bare host or `host:port` is plain TCP, as the firmware connects. */
private val MqttSchemes = listOf("tcp://", "mqtt://", "tls://", "ssl://", "mqtts://", "ws://", "wss://")
private val WebSocketSchemes = listOf("ws://", "wss://")

internal const val MQTT_BLANK_ERROR = "Enter the broker's address"
internal const val MQTT_SCHEME_ERROR = "Use a host, host:port, or a tcp://, tls://, ws:// or wss:// address"
internal const val MQTT_BROWSER_ERROR =
    "In a browser the broker needs a ws:// or wss:// address. mqtt.meshtastic.org has no WebSocket."
internal const val MQTT_ROOT_ERROR = "Enter the root topic, for example msh/US"
internal const val MQTT_PSK_ERROR = "The PSK must be a base64 key of 1, 16 or 32 bytes"

/**
 * Why [broker] cannot name a broker, or null when it can. [browser] targets accept only WebSocket addresses, since a
 * page cannot open raw sockets.
 */
internal fun mqttBrokerError(broker: String, browser: Boolean): String? {
    val b = broker.trim()
    if (b.isEmpty()) return MQTT_BLANK_ERROR
    val scheme = MqttSchemes.firstOrNull { b.startsWith(it, ignoreCase = true) }
    return when {
        browser && WebSocketSchemes.none { b.startsWith(it, ignoreCase = true) } -> MQTT_BROWSER_ERROR
        scheme == null && "://" in b -> MQTT_SCHEME_ERROR
        else -> runCatching { mqttEndpoint(b) }.exceptionOrNull()?.let { MQTT_SCHEME_ERROR }
    }
}

/** The endpoint [broker] names: a bare host or `host:port` is TCP on 1883; schemes follow [MqttEndpoint.parse]. */
internal fun mqttEndpoint(broker: String): MqttEndpoint {
    val b = broker.trim()
    val withScheme = if ("://" in b) b else "tcp://$b"
    val endpoint = MqttEndpoint.parse(withScheme)
    if (endpoint is MqttEndpoint.WebSocket) {
        require(b.substringAfter("://").substringBefore('/').isNotBlank()) { "missing host" }
    }
    return endpoint
}

/** The host of [broker], for the local network check. */
internal fun mqttHost(broker: String): String = when (val e = mqttEndpoint(broker)) {
    is MqttEndpoint.Tcp -> e.host
    is MqttEndpoint.WebSocket -> org.meshtastic.aether.webSocketHost(e.url)
}

/**
 * A connection to a Meshtastic MQTT broker through MQTTastic: subscribes to [choice]'s root topic and never publishes.
 * The engine reopens a dropped connection with its own backoff, so the client does not reconnect by itself.
 */
internal class MqttLink(private val choice: LinkChoice.Mqtt) : MqttFeed, SessionLink {
    private val client = MqttClient("aether-${Random.nextInt().toUInt().toString(HEX)}") {
        transportFactory = mqttTransports()
        autoReconnect = false
        cleanStart = true
        keepAliveSeconds = KEEP_ALIVE_SECONDS
        choice.username.takeIf { it.isNotBlank() }?.let { username = it }
        choice.password.takeIf { it.isNotEmpty() }?.let { password = it.encodeToByteString() }
    }

    override val frames: Flow<MqttFrame> = client.messages.map { MqttFrame(it.topic, it.payload.toByteArray()) }

    override val state: Flow<BrokerState> = client.connectionState.map {
        when (it) {
            ConnectionState.Connecting, is ConnectionState.Reconnecting -> BrokerState.Connecting
            ConnectionState.Connected -> BrokerState.Connected
            is ConnectionState.Disconnected -> BrokerState.Disconnected
        }
    }

    /** The default key always, and the PSK the person gave for a private channel. */
    private val keys = listOfNotNull(ChannelKeys.DEFAULT, ChannelKeys.parse(choice.psk))

    override val source = MqttMeshSource(this, keys, ::nowMillis)

    /** Connects and subscribes; a broker that refuses or cannot be reached throws the SDK's transport error. */
    override suspend fun connect() {
        try {
            client.connect(mqttEndpoint(choice.broker))
            client.subscribe(mqttSubscriptions(choice.rootTopic).associateWith { QoS.AT_MOST_ONCE })
        } catch (e: MqttException) {
            throw MeshtasticException.Transport(e.message ?: "MQTT connection failed", e)
        }
    }

    override suspend fun disconnect() {
        client.close()
    }

    private companion object {
        const val HEX = 16
        const val KEEP_ALIVE_SECONDS = 60
    }
}
