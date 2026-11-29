package org.meshtastic.aether.log

import kotlin.concurrent.Volatile
import kotlin.time.Clock

enum class Level { Debug, Info, Warn, Error }

fun interface LogSink {
    fun write(level: Level, line: String)
}

/** Dependency-free logging: one formatted line per call to every sink the platform installs. */
object Log {
    @Volatile
    var minLevel: Level = Level.Info

    /** Replaced in tests; the platform's sinks by default. */
    @Volatile
    var sinks: List<LogSink> = platformLogSinks()

    fun d(tag: String, message: String) = emit(Level.Debug, tag, message, null)

    /** A debug line built only when debug logging is on, for hot paths such as every packet heard. */
    inline fun d(tag: String, message: () -> String) {
        if (Level.Debug >= minLevel) emit(Level.Debug, tag, message(), null)
    }

    fun i(tag: String, message: String) = emit(Level.Info, tag, message, null)

    fun w(tag: String, message: String, error: Throwable? = null) = emit(Level.Warn, tag, message, error)

    fun e(tag: String, message: String, error: Throwable? = null) = emit(Level.Error, tag, message, error)

    @PublishedApi
    internal fun emit(level: Level, tag: String, message: String, error: Throwable?) {
        if (level < minLevel) return
        val line = format(Clock.System.now().toString(), level, tag, message, error)
        for (sink in sinks) sink.write(level, line)
    }

    internal fun format(timestamp: String, level: Level, tag: String, message: String, error: Throwable?): String {
        val base = "$timestamp ${level.name.uppercase().padEnd(LEVEL_WIDTH)} $tag: $message"
        return if (error == null) base else "$base (${error::class.simpleName}: ${error.message})"
    }
}

/** `debug`, `info`, `warn` or `error`, any case; null for anything else. */
fun parseLevel(text: String): Level? = Level.entries.firstOrNull { it.name.equals(text.trim(), ignoreCase = true) }

/** Levels pad to the longest name, so messages line up. */
private val LEVEL_WIDTH = Level.entries.maxOf { it.name.length }

expect fun platformLogSinks(): List<LogSink>
