package org.meshtastic.aether.ble

internal actual suspend fun ensureBlePermissions(): Boolean = AndroidBlePermissions.request?.invoke() ?: true
