package org.meshtastic.aether

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.skiaPaint
import org.meshtastic.aether.ui.KeyValueStore
import org.meshtastic.aether.update.BuildInfo
import org.meshtastic.aether.update.Channel
import org.meshtastic.sdk.RadioTransport
import org.meshtastic.sdk.transport.tcp.TcpTransport

private class JVMPlatform : Platform {
    override val name: String = "Java ${System.getProperty("java.version")}"
    override val supportsTcp: Boolean = true
    override val lookaheadMillis: Int = 400
    override val needsTapToStart: Boolean = false
    override val hasKeyboard: Boolean = true
    override val hasSystemBack: Boolean = false
    override val autoConnects: Boolean = true

    override fun resumeAudio() = Unit
}

internal actual fun getPlatform(): Platform = JVMPlatform()

private const val MILLIS_PER_MINUTE = 60_000

internal actual fun localOffsetMinutes(epochMillis: Long): Int =
    java.util.TimeZone.getDefault().getOffset(epochMillis) / MILLIS_PER_MINUTE

internal actual fun createTcpTransport(host: String, port: Int): RadioTransport? = TcpTransport(host, port)

internal actual suspend fun ensureLocalNetworkPermission(ask: Boolean): Boolean = true

/**
 * The Preferences node a build's settings live under: a snapshot keeps its own, as on Android, where it is a separate
 * app, so a snapshot's settings never leak into a release beside it.
 */
internal fun preferencesNode(channel: Channel): String =
    if (channel == Channel.SNAPSHOT) "org/meshtastic/aether-snapshot" else "org/meshtastic/aether"

/** Java Preferences under one node; a failing backing store (read-only home, sandbox) degrades to forgetting. */
private class PreferencesStore : KeyValueStore {
    private val prefs = java.util.prefs.Preferences.userRoot().node(preferencesNode(BuildInfo.CHANNEL))

    override fun get(key: String): String? = try {
        prefs.get(key, null)
    } catch (_: Exception) {
        null
    }

    override fun put(key: String, value: String) {
        try {
            prefs.put(key, value)
            prefs.flush()
        } catch (_: Exception) {
        }
    }

    override fun remove(key: String) {
        try {
            prefs.remove(key)
            prefs.flush()
        } catch (_: Exception) {
        }
    }
}

internal actual fun createKeyValueStore(): KeyValueStore = PreferencesStore()

internal actual fun readyToDraw(bitmap: ImageBitmap): ImageBitmap = bitmap

internal actual fun Paint.dither(on: Boolean) {
    skiaPaint.isDither = on
}
