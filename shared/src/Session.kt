package org.meshtastic.aether

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.DemoCapture
import org.meshtastic.aether.mesh.DemoMeshSource
import org.meshtastic.aether.mesh.MeshSource
import org.meshtastic.aether.mesh.normalizeRootTopic
import org.meshtastic.aether.ui.AmbientEngine
import org.meshtastic.aether.ui.DeepLink
import org.meshtastic.aether.ui.LOCAL_NETWORK_DENIED
import org.meshtastic.aether.ui.LinkChoice
import org.meshtastic.aether.ui.LiveLink
import org.meshtastic.aether.ui.LoopingReplaySource
import org.meshtastic.aether.ui.MqttLink
import org.meshtastic.aether.ui.PendingConnect
import org.meshtastic.aether.ui.SessionLink
import org.meshtastic.aether.ui.Settings
import org.meshtastic.aether.ui.Transport
import org.meshtastic.aether.ui.mqttChoiceError
import org.meshtastic.aether.ui.mqttHost
import org.meshtastic.aether.ui.nowMillis
import org.meshtastic.aether.ui.startFailureText
import org.meshtastic.aether.ui.unreachableText
import org.meshtastic.sdk.MeshtasticException

/**
 * One running session: where events come from, how to open the connection, how to close it, and the [transport] it
 * runs over ([Transport.Demo] for Demo Mode, null for the replay).
 */
internal class Session(
    val source: MeshSource,
    val open: suspend () -> Unit = {},
    val close: suspend () -> Unit = {},
    val seed: Long = nowMillis(),
    val failureText: (Throwable) -> String = { unreachableText(null) },
    val transport: Transport? = null,
) {
    /** Demo Mode, which holds the long form at its full level. */
    val demo: Boolean get() = transport == Transport.Demo
}

/** A session on a live radio link; a failed open names [target]. */
private fun liveSession(link: LiveLink, target: String, transport: Transport): Session =
    Session(
        link.source,
        link::connect,
        link::disconnect,
        failureText = { unreachableText(target) },
        transport = transport,
    )

/**
 * The local network permission for one session: the first [check] asks, and after a denial later checks only look,
 * so a retrying link never prompts again but still picks up a grant made in system settings.
 */
internal class LocalNetworkGate(private val permit: suspend (ask: Boolean) -> Boolean) {
    var denied = false
        private set

    suspend fun check(): Boolean {
        denied = !permit(!denied)
        return !denied
    }
}

/**
 * A live session over the network to [host]. A local host opens only once [gate] allows it; any other host still
 * tries, since the permission does not cover the internet.
 */
private fun networkSession(
    link: SessionLink,
    target: String,
    host: String,
    transport: Transport,
    gate: LocalNetworkGate = LocalNetworkGate(::ensureLocalNetworkPermission),
): Session = Session(
    link.source,
    open = {
        if (!gate.check() && isLocalHost(host)) throw MeshtasticException.Transport(LOCAL_NETWORK_DENIED, null)
        link.connect()
    },
    close = link::disconnect,
    failureText = { if (gate.denied) LOCAL_NETWORK_DENIED else unreachableText(target) },
    transport = transport,
)

internal fun sessionFor(choice: LinkChoice): Session = when (choice) {
    LinkChoice.Demo -> {
        Log.i("app", "session demo")
        Session(DemoMeshSource(::nowMillis), transport = Transport.Demo)
    }
    LinkChoice.Replay -> {
        Log.i("app", "session replay")
        Session(LoopingReplaySource(DemoCapture::lines, speed = 1.0, nowMillis = ::nowMillis))
    }
    is LinkChoice.Tcp -> {
        val link = LiveLink.tcp(choice.host, choice.port) ?: error("TCP is not available on this target")
        Log.i("app", "session tcp ${choice.host}:${choice.port}")
        networkSession(link, "${choice.host}:${choice.port}", choice.host, Transport.Network)
    }
    is LinkChoice.Ble -> {
        val link = LiveLink.ble(choice.radio) ?: error("Bluetooth is not available on this target")
        Log.i("app", "session ble ${choice.radio.name} ${choice.radio.address}")
        liveSession(link, choice.radio.name ?: choice.radio.address, Transport.Bluetooth)
    }
    is LinkChoice.Serial -> {
        val link = LiveLink.serial(choice.path) ?: error("USB serial is not available on this target")
        Log.i("app", "session serial ${choice.path}")
        liveSession(link, choice.label, Transport.Serial)
    }
    is LinkChoice.WebSocket -> {
        require(choice.url.startsWith("ws://") || choice.url.startsWith("wss://")) {
            "WebSocket address must start with ws:// or wss://"
        }
        val link = LiveLink.webSocket(choice.url)
        Log.i("app", "session websocket ${choice.url}")
        networkSession(link, choice.url, webSocketHost(choice.url), Transport.Network)
    }
    is LinkChoice.Mqtt -> {
        mqttChoiceError(choice)?.let { throw IllegalArgumentException(it) }
        val link = MqttLink(choice)
        Log.i("app", "session mqtt ${choice.broker} ${normalizeRootTopic(choice.rootTopic)}")
        networkSession(link, choice.broker, mqttHost(choice.broker), Transport.Mqtt)
    }
}

/**
 * Which screen shows and why: the session [host] runs, why the last start failed, and a pending reconnect. [engineFor]
 * builds the engine for a session that starts.
 */
@Stable
internal class AppSession(
    private val settings: Settings,
    private val host: SessionHost,
    private val engineFor: (Session) -> AmbientEngine,
    failure: String?,
    pending: PendingConnect?,
) {
    val session: Session? get() = host.running?.session
    var failure by mutableStateOf(failure)
    var pending by mutableStateOf(pending)

    /** Starts [choice] and saves it as the link to reconnect to; a link that cannot start shows why. */
    fun start(choice: LinkChoice) {
        try {
            begin(sessionFor(choice))
            failure = null
            pending = null
            settings.link = choice
            settings.reconnects = true
        } catch (e: IllegalArgumentException) {
            failStart(e) // an address the endpoint parsers reject (sessionFor's and the SDK's require())
        } catch (e: IllegalStateException) {
            failStart(e) // a transport this target lacks (sessionFor's error())
        } catch (e: MeshtasticException) {
            failStart(e) // a serial port that cannot be opened: not granted, detached or gone
        }
    }

    private fun failStart(e: Exception) {
        Log.e("app", "could not start session", e)
        failure = startFailureText(e)
    }

    /** Plays [session], ending any running one. */
    fun begin(session: Session) {
        host.start(session, engineFor(session))
    }

    /**
     * Acts on a deep link that arrived while the app runs: ends any session, then shows the connect screen, asking to
     * connect when [link] names a connection.
     */
    fun open(link: DeepLink) {
        stop()
        failure = null
        pending = (link as? DeepLink.Connect)?.let { PendingConnect(it.link) }
    }

    /** Back to the connect screen, with no reconnect pending. */
    fun stop() {
        host.stop()
        pending = null
    }

    /**
     * The person's Disconnect: back to the connect screen, and the next launch stays there too, with the saved
     * connection still filled in to choose again.
     */
    fun disconnect() {
        stop()
        settings.reconnects = false
    }
}
