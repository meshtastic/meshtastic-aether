@file:OptIn(ExperimentalWasmJsInterop::class)

package org.meshtastic.aether

import androidx.compose.ui.graphics.ImageBitmap
import org.meshtastic.aether.ui.KeyValueStore
import org.meshtastic.sdk.RadioTransport
import kotlin.js.ExperimentalWasmJsInterop

internal actual fun getPlatform(): Platform = WasmPlatform()

@JsFun("(ms) => -new Date(ms).getTimezoneOffset()")
private external fun jsOffsetMinutes(ms: Double): Int

internal actual fun localOffsetMinutes(epochMillis: Long): Int = jsOffsetMinutes(epochMillis.toDouble())

internal actual fun createTcpTransport(host: String, port: Int): RadioTransport? = null

internal actual suspend fun ensureLocalNetworkPermission(ask: Boolean): Boolean = true

@JsFun("(k) => { try { return localStorage.getItem(k); } catch (e) { return null; } }")
private external fun storageGet(key: String): String?

@JsFun("(k, v) => { try { localStorage.setItem(k, v); } catch (e) {} }")
private external fun storagePut(key: String, value: String)

@JsFun("(k) => { try { localStorage.removeItem(k); } catch (e) {} }")
private external fun storageRemove(key: String)

private class LocalStorageStore : KeyValueStore {
    override fun get(key: String): String? = storageGet(PREFIX + key)

    override fun put(key: String, value: String) = storagePut(PREFIX + key, value)

    override fun remove(key: String) = storageRemove(PREFIX + key)

    private companion object {
        /** Keeps Aether's keys apart from any other app on the same origin. */
        const val PREFIX = "aether."
    }
}

internal actual fun createKeyValueStore(): KeyValueStore = LocalStorageStore()

internal actual fun readyToDraw(bitmap: ImageBitmap): ImageBitmap = bitmap
