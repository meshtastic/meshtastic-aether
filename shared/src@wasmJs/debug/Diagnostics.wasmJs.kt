package org.meshtastic.aether.debug

import org.meshtastic.aether.log.LogSink

/** The browser runs one thread. */
internal actual fun syncLock(): SyncLock = SyncLock { block -> block() }

/** The browser console has every line. */
internal actual fun diagnosticSinks(): List<LogSink> = emptyList()

internal actual fun platformLogExport(): LogExport? = null
