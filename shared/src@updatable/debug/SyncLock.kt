package org.meshtastic.aether.debug

internal actual fun syncLock(): SyncLock {
    val monitor = Any()
    return SyncLock { block -> synchronized(monitor) { block() } }
}
