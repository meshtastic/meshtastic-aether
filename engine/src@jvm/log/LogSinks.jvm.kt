package org.meshtastic.aether.log

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.concurrent.Volatile

actual fun platformLogSinks(): List<LogSink> = listOf(
    LogSink { _, line -> println(line) },
    FileLogSink(defaultLogFile()),
)

/** `~/Library/Logs/MeshtasticAether` on macOS, `$XDG_STATE_HOME` or `~/.local/state` elsewhere. */
fun defaultLogFile(): File {
    val home = System.getProperty("user.home")
    val mac = System.getProperty("os.name").orEmpty().startsWith("Mac")
    val dir = if (mac) {
        File(home, "Library/Logs/MeshtasticAether")
    } else {
        File(System.getenv("XDG_STATE_HOME") ?: "$home/.local/state", "meshtastic-aether")
    }
    return File(dir, "aether.log")
}

private const val DEFAULT_MAX_LOG_BYTES = 5L * 1024 * 1024

/** Appends lines to [file]; once it passes [maxBytes] it is moved to `<name>.1` (one generation kept). */
class FileLogSink(private val file: File, private val maxBytes: Long = DEFAULT_MAX_LOG_BYTES) : LogSink {
    private val lock = Any()
    private val backup = File(file.path + ".1")

    @Volatile
    private var failed = false
    private var written = 0L

    init {
        runCatching {
            file.parentFile?.mkdirs()
            rotateIfFull()
            written = if (file.exists()) file.length() else 0L
        }.onFailure { failed = true }
    }

    override fun write(level: Level, line: String) {
        if (failed) return
        synchronized(lock) {
            if (failed) return
            runCatching {
                if (written > maxBytes) rotateIfFull()
                val text = line + "\n"
                file.appendText(text)
                written += text.toByteArray().size
            }.onFailure { failed = true }
        }
    }

    private fun rotateIfFull() {
        if (file.exists() && file.length() > maxBytes) {
            Files.move(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING)
            written = 0L
        }
    }
}
