package org.meshtastic.aether.debug

/**
 * The newest log lines, at most [maxLines] and [maxChars] characters together, oldest dropped first. Any thread may
 * log, so every call takes the lock.
 */
internal class RecentLines(private val maxLines: Int, private val maxChars: Int) {
    private val lines = ArrayDeque<String>()
    private var chars = 0
    private val lock = syncLock()

    fun add(line: String) = lock.guard {
        lines.addLast(line)
        chars += line.length + 1
        while (lines.size > maxLines || (chars > maxChars && lines.size > 1)) chars -= lines.removeFirst().length + 1
    }

    fun text(): String {
        var out = ""
        lock.guard { out = lines.joinToString("\n") }
        return out
    }
}

/** A mutual-exclusion lock where the platform has threads; a no-op where it has one. */
internal fun interface SyncLock {
    fun guard(block: () -> Unit)
}

internal expect fun syncLock(): SyncLock
