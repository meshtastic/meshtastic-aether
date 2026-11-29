@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.aether.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.meshtastic.aether.ble.bleSupported
import org.meshtastic.aether.getPlatform
import org.meshtastic.aether.mesh.ChannelKeys
import org.meshtastic.aether.mesh.normalizeRootTopic
import org.meshtastic.aether.serial.serialSupported

/**
 * The prefilled address of the firmware's WebSocket phone API (ESP32 and meshtasticd both serve `/api/v1/ws`).
 * The browser gets `wss://`, because an HTTPS page may only open that; the native apps get `ws://`, because a stock
 * node's certificate is self-signed and they would refuse it.
 */
internal fun defaultWebSocketUrl(secure: Boolean): String =
    if (secure) "wss://meshtastic.local/api/v1/ws" else "ws://meshtastic.local/api/v1/ws"

private const val DEFAULT_HOST = "meshtastic.local"

/**
 * A pending connect, shown as a banner: an automatic reconnect while [countdown] runs, or, when [confirm], a deep
 * link's connection that waits for Connect.
 */
internal class PendingConnect(val link: LinkChoice, val countdown: Countdown, val confirm: Boolean = false) {
    val label: String get() = link.label()

    /** The seconds the countdown started with, for the progress bar. */
    val totalSeconds: Int = countdown.secondsLeft

    /** The banner line for [seconds] left. */
    fun text(seconds: Int): String = if (confirm) question() else line("$seconds s")

    /** [text] for a screen reader, with the unit spelled out. */
    fun spoken(seconds: Int): String =
        if (confirm) question() else line(if (seconds == 1) "1 second" else "$seconds seconds")

    private fun question(): String = "Connect to $label?"

    private fun line(time: String): String =
        if (link == LinkChoice.Demo) "Starting Demo Mode in $time" else "Connecting to $label in $time"

    companion object {
        /** A deep link's [link], asked about rather than counted down. */
        fun confirm(link: LinkChoice): PendingConnect = PendingConnect(link, Countdown(0), confirm = true)
    }
}

internal fun LinkChoice.label(): String = when (this) {
    LinkChoice.Demo -> "the demo"
    LinkChoice.Replay -> "the capture replay"
    is LinkChoice.Tcp -> "$host:$port"
    is LinkChoice.WebSocket -> url
    is LinkChoice.Ble -> radio.name ?: radio.address
    is LinkChoice.Serial -> label
    is LinkChoice.Mqtt -> broker
}

/**
 * The Network fields read as a link, or the reason they cannot be: a `ws://` or `wss://` address is a WebSocket link,
 * anything else a TCP host, where a blank port means the default and anything else must be 1..65535.
 */
internal sealed interface NetworkEntry {
    data class Valid(val link: LinkChoice) : NetworkEntry

    data class Invalid(val message: String) : NetworkEntry
}

internal const val PORT_ERROR = "Port must be a number from 1 to 65535"
internal const val HOST_ERROR = "Enter the node's address"
internal const val WS_BLANK_ERROR = "Enter the WebSocket URL"
internal const val WS_SCHEME_ERROR = "The URL must start with ws:// or wss:// and name a host"

/** Whether [address] is meant as a WebSocket URL, by its scheme in any case. */
internal fun isWebSocketAddress(address: String): Boolean =
    address.trim().let { a -> listOf("ws://", "wss://").any { a.startsWith(it, ignoreCase = true) } }

/**
 * The Network pane's [address] and [port] as a link. [tcp] targets take a host and port or a WebSocket URL; a browser
 * takes only the URL, since it cannot open a TCP socket.
 */
internal fun networkEntry(address: String, port: String, tcp: Boolean = true): NetworkEntry {
    val h = address.trim()
    val p = port.trim()
    val number = p.toIntOrNull()
    return when {
        isWebSocketAddress(h) || !tcp ->
            webSocketError(h)?.let { NetworkEntry.Invalid(it) } ?: NetworkEntry.Valid(LinkChoice.WebSocket(h))
        h.isEmpty() -> NetworkEntry.Invalid(HOST_ERROR)
        p.isEmpty() -> NetworkEntry.Valid(LinkChoice.Tcp(h, LinkChoice.DEFAULT_TCP_PORT))
        number == null || number !in 1..MAX_TCP_PORT -> NetworkEntry.Invalid(PORT_ERROR)
        else -> NetworkEntry.Valid(LinkChoice.Tcp(h, number))
    }
}

private const val MAX_TCP_PORT = 65_535

/**
 * Why [url] cannot be a WebSocket link, or null when it can: it needs a `ws://` or `wss://` scheme and a host after it.
 */
internal fun webSocketError(url: String): String? {
    val u = url.trim()
    if (u.isEmpty()) return WS_BLANK_ERROR
    val scheme = listOf("ws://", "wss://").firstOrNull { u.startsWith(it, ignoreCase = true) }
    val rest = scheme?.let { u.substring(it.length) }
    return if (rest.isNullOrBlank() || rest.startsWith("/")) WS_SCHEME_ERROR else null
}

/**
 * The link the visible fields describe for [kind], or null while they are invalid or the kind needs a pick (Bluetooth).
 */
internal fun currentLink(kind: Transport, form: ConnectForm): LinkChoice? = when (kind) {
    Transport.Demo -> LinkChoice.Demo
    Transport.Network -> (networkEntry(form.host, form.port, form.tcp) as? NetworkEntry.Valid)?.link
    Transport.Mqtt -> form.mqtt.link()
    Transport.Bluetooth, Transport.Serial -> null
}

/** The MQTT pane's fields as typed; [browser] accepts only WebSocket brokers. */
internal data class MqttEntry(
    val broker: String = LinkChoice.PUBLIC_BROKER,
    val rootTopic: String = LinkChoice.DEFAULT_ROOT_TOPIC,
    val username: String = LinkChoice.PUBLIC_USERNAME,
    val password: String = LinkChoice.PUBLIC_PASSWORD,
    val psk: String = "",
    val browser: Boolean = false,
) {
    val brokerError: String? get() = mqttBrokerError(broker, browser)
    val rootError: String? get() = mqttRootError(rootTopic)
    val pskError: String? get() = if (ChannelKeys.isValid(psk)) null else MQTT_PSK_ERROR

    /** Whether [broker] is the public broker, whose shared login needs no fields and is always the one sent. */
    val publicBroker: Boolean
        get() = brokerError == null && mqttHost(broker).equals(LinkChoice.PUBLIC_BROKER, ignoreCase = true)

    /** The link these fields describe, or null while one of them is in error. */
    fun link(): LinkChoice.Mqtt? = if (listOfNotNull(brokerError, rootError, pskError).isNotEmpty()) {
        null
    } else {
        val (user, pass) = if (publicBroker) {
            LinkChoice.PUBLIC_USERNAME to LinkChoice.PUBLIC_PASSWORD
        } else {
            username.trim() to password
        }
        LinkChoice.Mqtt(broker.trim(), normalizeRootTopic(rootTopic), user, pass, psk.trim())
    }
}

/**
 * What the connect screen opens with: [pending] is a saved link about to reconnect, [failure] is why the last attempt
 * did not start, [lastNetwork] (TCP or WebSocket) and [lastMqtt] prefill the Network and MQTT fields, and
 * [lastTransport] picks the pane.
 */
@Stable
internal data class ConnectContext(
    val pending: PendingConnect?,
    val failure: String?,
    val lastNetwork: LinkChoice? = null,
    val lastTransport: Transport? = null,
    val lastMqtt: LinkChoice.Mqtt? = null,
)

/**
 * What this target can connect over, by default the platform's capabilities. [secureWebSocket] prefills `wss://`;
 * [focusChooser] starts a D-pad or keyboard user on the link chooser.
 */
@Stable
internal data class ConnectTarget(
    val supportsTcp: Boolean = getPlatform().supportsTcp,
    val bluetooth: Boolean = bleSupported(),
    val serial: Boolean = serialSupported(),
    val secureWebSocket: Boolean = getPlatform().isBrowser,
    val focusChooser: Boolean = false,
)

/**
 * The connect screen's edits: the Network and MQTT fields, the pane shown, and the pane of the last attempt. [host] is
 * a TCP host or a WebSocket URL; [tcp] is false in a browser, where it must be the URL.
 */
@Stable
internal class ConnectForm(
    host: String,
    port: String,
    kind: Transport,
    mqtt: MqttEntry = MqttEntry(),
    val tcp: Boolean = true,
) {
    var host by mutableStateOf(host)
    var port by mutableStateOf(port)
    var kind by mutableStateOf(kind)
    var mqtt by mutableStateOf(mqtt)

    /** The pane that started the last attempt; its failure shows only there. */
    var chosen by mutableStateOf<Transport?>(null)

    /** Whether the last failure belongs on [pane]. */
    fun failureShowsOn(pane: Transport): Boolean = chosen == null || chosen == pane

    companion object {
        /** Keeps the typed fields and the pane across a visit to the settings screen. */
        val Saver: Saver<ConnectForm, Any> = listSaver(
            save = {
                val m = it.mqtt
                listOf(it.host, it.port, it.tcp.toString(), it.kind.name) +
                    listOf(m.broker, m.rootTopic, m.username, m.password, m.psk, m.browser.toString())
            },
            restore = {
                val m = it.drop(FORM_FIELDS).iterator()
                val mqtt = MqttEntry(m.next(), m.next(), m.next(), m.next(), m.next(), m.next().toBoolean())
                val kind = transportNamed(it[FORM_FIELDS - 1]) ?: Transport.Network
                ConnectForm(it[0], it[1], kind, mqtt, tcp = it[2].toBoolean())
            },
        )
    }
}

/** The saved fields ahead of the MQTT ones: address, port, whether TCP is open and the pane. */
private const val FORM_FIELDS = 4

private fun connectForm(context: ConnectContext, kinds: List<Transport>, target: ConnectTarget): ConnectForm {
    val pending = context.pending
    val pendingLink = pending?.link
    // A deep link's question or a pending WebSocket fills the address; a countdown keeps the last typed one.
    val asked = pendingLink?.takeIf { pending.confirm || it is LinkChoice.WebSocket }
    val last = (asked ?: context.lastNetwork)?.takeIf { target.supportsTcp || it is LinkChoice.WebSocket }
    val defaultAddress = if (target.supportsTcp) DEFAULT_HOST else defaultWebSocketUrl(target.secureWebSocket)
    return ConnectForm(
        host = when (last) {
            is LinkChoice.Tcp -> last.host
            is LinkChoice.WebSocket -> last.url
            else -> defaultAddress
        },
        port = ((last as? LinkChoice.Tcp)?.port ?: LinkChoice.DEFAULT_TCP_PORT).toString(),
        kind = initialTransport(kinds, pendingLink?.transport(), context.lastTransport),
        mqtt = mqttEntry(context.lastMqtt, browser = target.secureWebSocket),
        tcp = target.supportsTcp,
    )
}

/**
 * The MQTT fields prefilled from [last], else for the public broker. A browser cannot open its TCP port, so there the
 * broker starts blank for a WebSocket address.
 */
internal fun mqttEntry(last: LinkChoice.Mqtt?, browser: Boolean): MqttEntry = when {
    last != null -> MqttEntry(last.broker, last.rootTopic, last.username, last.password, last.psk, browser)
    browser -> MqttEntry(broker = "", browser = true)
    else -> MqttEntry()
}

/**
 * The first screen: a node over Network (TCP or WebSocket), Bluetooth, USB or MQTT, or the demo, chosen with
 * [LinkTypeChooser].
 * A pending reconnect in [context] is cancelled by any edit or chooser change, and Connect now uses what is on screen.
 * [onKind] hears each chooser change, so the next launch opens on it.
 */
@Composable
internal fun ConnectScreen(
    onChoose: (LinkChoice) -> Unit,
    context: ConnectContext,
    modifier: Modifier = Modifier,
    target: ConnectTarget = remember { ConnectTarget() },
    onKind: (Transport) -> Unit = {},
) {
    // Once per visit: a layout change recomposes the chooser and must not pull focus out of a field being typed in.
    var focusChooser by remember { mutableStateOf(target.focusChooser) }
    val kinds = availableTransports(target.bluetooth, target.serial)
    val form = rememberSaveable(saver = ConnectForm.Saver) { connectForm(context, kinds, target) }
    val selected = if (form.kind in kinds) form.kind else kinds.first()
    val pending = context.pending

    fun cancelPending() {
        pending?.countdown?.cancel()
    }

    fun choose(from: Transport, link: LinkChoice) {
        form.chosen = from
        onChoose(link)
    }

    val link = currentLink(selected, form)
    val active = pending?.takeIf { !it.countdown.cancelled }
    val fields: @Composable ColumnScope.(Boolean) -> Unit = { sideBySide ->
        LinkFields(selected, form, sideBySide, ::cancelPending, ::choose)
        if (context.failure != null && form.failureShowsOn(selected)) ErrorSurface(context.failure)
    }
    val slots = ConnectSlots(
        banner = active?.let { p ->
            // A deep link's question connects to the link it names; a countdown's Connect now uses what is on screen.
            val now = if (p.confirm) {
                { choose(p.link.transport() ?: selected, p.link) }
            } else {
                link?.let { l -> { choose(selected, l) } }
            }
            { CountdownBanner(p, onNow = now) }
        },
        heading = { PaneHeading(selected) },
        chooser = {
            LinkTypeChooser(kinds, selected, onSelect = {
                cancelPending()
                form.kind = it
                onKind(it)
            }, onStartFocus = if (focusChooser) { { focusChooser = false } } else null)
        },
        fields = fields,
        primary = if (selected.picksFromList) null else { { PrimaryButton(selected, link) { choose(selected, it) } } },
    )
    ConnectLayout(slots, modifier)
}
