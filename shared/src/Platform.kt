package org.meshtastic.aether

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import org.meshtastic.aether.ui.KeyValueStore
import org.meshtastic.mqtt.MqttTransportFactory
import org.meshtastic.sdk.RadioTransport

/** What the running target can and cannot do; the UI branches on these flags, never on [name]. */
internal interface Platform {
    /** Human-readable target, for the log only. */
    val name: String

    /** Whether [createTcpTransport] returns a transport on this target (the browser cannot open raw sockets). */
    val supportsTcp: Boolean

    /** How far ahead of the speaker the composer fills: 250-500 ms natively, longer on the web. */
    val lookaheadMillis: Int

    /** The browser keeps audio suspended until a gesture, so the app opens on a tap-to-start screen there. */
    val needsTapToStart: Boolean

    /** Whether a hardware keyboard is the usual input; decides whether hints name keys or only say tap. */
    val hasKeyboard: Boolean

    /** True where the system has its own Back control (Android); Escape and the HUD close are enough elsewhere. */
    val hasSystemBack: Boolean

    /** The web build: an HTTPS page may only open `wss://`, so the WebSocket address defaults to it. */
    val isBrowser: Boolean get() = false

    /** A television: a remote with a D-pad and Select is the input, so hints name Select and Back, not taps or keys. */
    val isTelevision: Boolean get() = false

    /** Whether the app may reconnect to the saved link on launch; false where a tap is needed first anyway. */
    val autoConnects: Boolean

    /** Called from a click or key handler; lets a suspended audio context run. */
    fun resumeAudio()
}

internal expect fun getPlatform(): Platform

/**
 * The local UTC offset in minutes at [epochMillis], from the platform's own time API (the browser has no tz database to
 * load).
 */
internal expect fun localOffsetMinutes(epochMillis: Long): Int

/** A TCP link to a node's port, or null where the target has none. */
internal expect fun createTcpTransport(host: String, port: Int): RadioTransport?

/**
 * Whether links to the local network may open. Android 17 blocks them for an app targeting it until
 * ACCESS_LOCAL_NETWORK is granted; with [ask] false a missing grant returns false without prompting.
 */
internal expect suspend fun ensureLocalNetworkPermission(ask: Boolean): Boolean

/** The platform's small persistent string store: Preferences, SharedPreferences, NSUserDefaults or localStorage. */
internal expect fun createKeyValueStore(): KeyValueStore

/** The MQTT transports this target has: TCP, TLS and WebSocket natively, WebSocket alone in the browser. */
internal expect fun mqttTransports(): MqttTransportFactory

/**
 * [bitmap] made ready to draw every frame: drawn once and never changed, it is handed to the GPU once instead of with
 * each frame, which a weak TV GPU cannot afford for a sprite drawn hundreds of times a frame.
 */
internal expect fun readyToDraw(bitmap: ImageBitmap): ImageBitmap

/** Sets Skia's dither flag on this paint, which dithers the gradients it fills so they do not band. */
internal expect fun Paint.dither(on: Boolean)
