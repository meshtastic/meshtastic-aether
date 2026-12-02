package org.meshtastic.aether.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.io.bytestring.encodeToByteString
import org.meshtastic.aether.getPlatform
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.BrokerState
import org.meshtastic.aether.mesh.ChannelKeys
import org.meshtastic.aether.mesh.MqttFeed
import org.meshtastic.aether.mesh.MqttFrame
import org.meshtastic.aether.mesh.MqttMeshSource
import org.meshtastic.aether.mesh.mqttSubscriptions
import org.meshtastic.aether.mesh.normalizeRootTopic
import org.meshtastic.aether.mqttTransports
import org.meshtastic.mqtt.ConnectionState
import org.meshtastic.mqtt.MqttClient
import org.meshtastic.mqtt.MqttEndpoint
import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.MqttTransport
import org.meshtastic.mqtt.MqttTransportFactory
import org.meshtastic.mqtt.QoS
import org.meshtastic.sdk.MeshtasticException
import kotlin.random.Random

/** The schemes a broker address may start with; a bare host or `host:port` is plain TCP, as the firmware connects. */
private val MqttSchemes = listOf("tcp://", "mqtt://", "tls://", "ssl://", "mqtts://", "ws://", "wss://")
private val WebSocketSchemes = listOf("ws://", "wss://")

private const val HEX_RADIX = 16
private const val TAG = "mqtt"

internal const val MQTT_BLANK_ERROR = "Enter the broker's address"
internal const val MQTT_SCHEME_ERROR = "Use a host, host:port, or a tcp://, tls://, ws:// or wss:// address"
internal const val MQTT_BROWSER_ERROR =
    "In a browser the broker needs a ws:// or wss:// address. mqtt.meshtastic.org has no WebSocket."
internal const val MQTT_ROOT_ERROR = "Enter the root topic, for example msh/US"
internal const val MQTT_WILDCARD_ERROR = "The root topic can't hold the # or + wildcards"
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

/**
 * The link `--mqtt` asks for, or the error its value is: [broker], else the public broker with its shared login, as
 * the connect screen's MQTT pane starts, under [root], else `msh/US`. There is no login flag, so any other broker
 * connects without one.
 */
internal fun mqttLaunchLink(broker: String?, root: String?): Pair<LinkChoice.Mqtt?, String?> {
    val entry = MqttEntry(
        broker = broker ?: LinkChoice.PUBLIC_BROKER,
        rootTopic = root ?: LinkChoice.DEFAULT_ROOT_TOPIC,
        username = "",
        password = "",
    )
    val error = entry.brokerError?.let { "Cannot use --mqtt \"$broker\": $it." }
        ?: entry.rootError?.let { "Cannot use --mqtt-topic \"${root.orEmpty()}\": $it." }
    return entry.link() to error
}

/** Why [root] cannot be a root topic, or null when it can; a trailing `/#` is dropped first by [normalizeRootTopic]. */
internal fun mqttRootError(root: String): String? {
    val r = normalizeRootTopic(root)
    return when {
        r.isEmpty() -> MQTT_ROOT_ERROR
        '#' in r || '+' in r -> MQTT_WILDCARD_ERROR
        else -> null
    }
}

/** Why [choice] cannot be opened on this platform, or null when it can. */
internal fun mqttChoiceError(choice: LinkChoice.Mqtt): String? =
    mqttBrokerError(choice.broker, getPlatform().isBrowser) ?: mqttRootError(choice.rootTopic)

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

/**
 * Why the broker or network ended a connection, as the log shows it: the MQTT 5 reason code names a broker's own
 * decision, such as another client taking over the session, while a network drop has none.
 */
internal fun dropReason(reason: MqttException?): String {
    if (reason == null) return "no reason given"
    val code = reason.reasonCode
    return "${code.name} (0x${code.value.toString(HEX_RADIX)}) ${reason.message.orEmpty()}".trim()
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
    private val endpoint = mqttEndpoint(choice.broker)

    /** Fresh for each link, so two installs on one broker never take over each other's session. */
    private val clientId = "aether-${Random.nextInt().toUInt().toString(HEX)}"

    private val client = MqttClient(clientId) {
        transportFactory = OnlyEndpoint(endpoint, mqttTransports())
        autoReconnect = false
        cleanStart = true
        keepAliveSeconds = KEEP_ALIVE_SECONDS
        // Some brokers send topic aliases to a client that offered none, a protocol error that drops the link.
        topicAliasMaximum = TOPIC_ALIAS_MAXIMUM
        choice.username.takeIf { it.isNotBlank() }?.let { username = it }
        choice.password.takeIf { it.isNotEmpty() }?.let { password = it.encodeToByteString() }
    }

    override val frames: Flow<MqttFrame> = client.messages.map { MqttFrame(it.topic, it.payload.toByteArray()) }

    /**
     * Whether this connection's subscriptions were accepted; the link is Connected only after that. It stays set
     * through a drop, until the next [connect], so the drop reads as Lost even when Connected was never collected.
     */
    private val subscribed = MutableStateFlow(false)

    // The client reports Connected before the subscribe; telling the engine then would end its reopen mid-subscribe.
    override val state: Flow<BrokerState> = combine(client.connectionState, subscribed) { c, sub ->
        when (c) {
            ConnectionState.Connecting, is ConnectionState.Reconnecting -> BrokerState.Connecting
            ConnectionState.Connected -> if (sub) BrokerState.Connected else BrokerState.Connecting
            is ConnectionState.Disconnected -> if (sub) {
                Log.w(TAG, "broker dropped the link: ${dropReason(c.reason)}")
                BrokerState.Lost
            } else {
                BrokerState.Disconnected
            }
        }
    }

    /** The default key always, and the PSK the person gave for a private channel. */
    private val keys = listOfNotNull(ChannelKeys.DEFAULT, ChannelKeys.parse(choice.psk))

    override val source = MqttMeshSource(this, keys, ::nowMillis)

    /** Connects and subscribes; a broker that refuses or cannot be reached throws the SDK's transport error. */
    override suspend fun connect() {
        subscribed.value = false
        var connected = false
        Log.i(TAG, "connecting as $clientId")
        try {
            client.connect(endpoint)
            connected = true
            client.subscribe(mqttSubscriptions(choice.rootTopic).associateWith { QoS.AT_MOST_ONCE })
            subscribed.value = true
        } catch (e: MqttException) {
            if (connected) withContext(NonCancellable) { runCatching { client.disconnect() } }
            throw MeshtasticException.Transport(e.message ?: "MQTT connection failed", e)
        } catch (e: TimeoutCancellationException) {
            // The client's own deadline, such as a SUBACK that never comes: a failure to retry, not our cancellation.
            if (connected) withContext(NonCancellable) { runCatching { client.disconnect() } }
            if (!currentCoroutineContext().isActive) throw e
            throw MeshtasticException.Transport("The broker did not answer in time", e)
        } catch (e: CancellationException) {
            if (connected) withContext(NonCancellable) { runCatching { client.disconnect() } }
            throw e
        } catch (e: IllegalStateException) {
            // A refused redirect, or a drop between CONNACK and the subscribe ("Not connected"): both are retried.
            if (connected) withContext(NonCancellable) { runCatching { client.disconnect() } }
            throw MeshtasticException.Transport(e.message ?: "MQTT connection failed", e)
        }
    }

    override suspend fun disconnect() {
        client.close()
    }

    /**
     * Builds transports only to [allowed]: a broker may redirect the client elsewhere, and the app talks only to the
     * broker the person chose.
     */
    private class OnlyEndpoint(private val allowed: MqttEndpoint, private val inner: MqttTransportFactory) :
        MqttTransportFactory {
        override fun supports(endpoint: MqttEndpoint) = inner.supports(endpoint)

        override fun create(endpoint: MqttEndpoint): MqttTransport {
            if (endpoint != allowed) throw RedirectRefused()
            return inner.create(endpoint)
        }
    }

    private class RedirectRefused :
        IllegalStateException("The broker redirected to another server, which Aether does not follow")

    private companion object {
        const val HEX = 16
        const val KEEP_ALIVE_SECONDS = 60
        const val TOPIC_ALIAS_MAXIMUM = 32
    }
}
