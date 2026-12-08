package org.meshtastic.aether

import androidx.compose.ui.graphics.ImageBitmap
import org.meshtastic.aether.ui.KeyValueStore
import org.meshtastic.sdk.RadioTransport
import org.meshtastic.sdk.transport.tcp.TcpTransport
import platform.Foundation.NSDate
import platform.Foundation.NSTimeZone
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localTimeZone

internal actual fun getPlatform(): Platform = IOSPlatform()

private const val MILLIS_PER_SECOND = 1000.0
private const val SECONDS_PER_MINUTE = 60

internal actual fun localOffsetMinutes(epochMillis: Long): Int {
    val date = NSDate.dateWithTimeIntervalSince1970(epochMillis / MILLIS_PER_SECOND)
    return (NSTimeZone.localTimeZone.secondsFromGMTForDate(date) / SECONDS_PER_MINUTE).toInt()
}

internal actual fun createTcpTransport(host: String, port: Int): RadioTransport? = TcpTransport(host, port)

internal actual suspend fun ensureLocalNetworkPermission(ask: Boolean): Boolean = true

private class UserDefaultsStore : KeyValueStore {
    private val defaults = NSUserDefaults.standardUserDefaults

    override fun get(key: String): String? = defaults.stringForKey(key)

    override fun put(key: String, value: String) = defaults.setObject(value, forKey = key)

    override fun remove(key: String) = defaults.removeObjectForKey(key)
}

internal actual fun createKeyValueStore(): KeyValueStore = UserDefaultsStore()

internal actual fun readyToDraw(bitmap: ImageBitmap): ImageBitmap = bitmap
