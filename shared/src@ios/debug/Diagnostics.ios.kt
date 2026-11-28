package org.meshtastic.aether.debug

import org.meshtastic.aether.log.LogSink
import platform.Foundation.NSLock

internal actual fun syncLock(): SyncLock {
    val lock = NSLock()
    return SyncLock { block ->
        lock.lock()
        try {
            block()
        } finally {
            lock.unlock()
        }
    }
}

/** iOS has no export yet: Xcode's console has every line. */
internal actual fun diagnosticSinks(): List<LogSink> = emptyList()

internal actual fun platformLogExport(): LogExport? = null
