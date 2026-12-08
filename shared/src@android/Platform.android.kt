package org.meshtastic.aether

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.meshtastic.aether.audio.AndroidAudioRoute
import org.meshtastic.aether.ui.KeyValueStore
import org.meshtastic.aether.ui.MemoryStore
import org.meshtastic.sdk.RadioTransport
import org.meshtastic.sdk.transport.tcp.TcpTransport

internal class AndroidPlatform : Platform {
    override val name: String = "Android ${Build.VERSION.SDK_INT}"
    override val supportsTcp: Boolean = true
    override val lookaheadMillis: Int = 400
    override val needsTapToStart: Boolean = false
    override val hasKeyboard: Boolean = false
    override val hasSystemBack: Boolean = true
    override val isTelevision: Boolean = isTelevisionUiMode(AndroidAppContext.context)
    override val autoConnects: Boolean = true

    override fun resumeAudio() = Unit
}

/** The system reports a television UI mode on Android TV, Google TV and Fire TV. */
private fun isTelevisionUiMode(context: Context?): Boolean {
    val uiMode = context?.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}

internal actual fun getPlatform(): Platform = AndroidPlatform()

private const val MILLIS_PER_MINUTE = 60_000

internal actual fun localOffsetMinutes(epochMillis: Long): Int =
    java.util.TimeZone.getDefault().getOffset(epochMillis) / MILLIS_PER_MINUTE

internal actual fun createTcpTransport(host: String, port: Int): RadioTransport? = TcpTransport(host, port)

/** The first SDK that enforces ACCESS_LOCAL_NETWORK, for an app that targets it. */
private const val LOCAL_NETWORK_SDK = 37

/** The runtime permission Android 17 requires before a socket to the local network opens. */
const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

/** Set by the host activity: asks for [LOCAL_NETWORK_PERMISSION] and returns whether it was granted. */
object AndroidLocalNetworkPermission {
    var request: (suspend () -> Boolean)? = null
}

internal actual suspend fun ensureLocalNetworkPermission(ask: Boolean): Boolean {
    val context = AndroidAppContext.context
    if (Build.VERSION.SDK_INT < LOCAL_NETWORK_SDK || context == null) return true
    val granted = context.checkSelfPermission(LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED
    return granted || (ask && AndroidLocalNetworkPermission.request?.invoke() == true)
}

/**
 * Set by the host activity before the first composition; the saved link and brightness need a [Context], and the audio
 * sink asks it where sound is going.
 */
object AndroidAppContext {
    var context: Context? = null
        set(value) {
            field = value
            AndroidAudioRoute.context = value
        }
}

private class SharedPreferencesStore(context: Context) : KeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences("meshtastic-aether", Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()

    override fun remove(key: String) = prefs.edit().remove(key).apply()
}

internal actual fun createKeyValueStore(): KeyValueStore =
    AndroidAppContext.context?.let { SharedPreferencesStore(it) } ?: MemoryStore()

// A mutable bitmap goes to the GPU again on every frame it is drawn; an immutable copy is uploaded once.
internal actual fun readyToDraw(bitmap: ImageBitmap): ImageBitmap =
    bitmap.asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        .also { it.prepareToDraw() }
        .asImageBitmap()
