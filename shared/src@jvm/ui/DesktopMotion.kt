package org.meshtastic.aether.ui

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.visual.ReducedMotion
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "motion"
private const val READ_TIMEOUT_SECONDS = 2L
private const val POLL_MILLIS = 30_000L

/**
 * Keeps [ReducedMotion] on the desktop's own setting: macOS's Reduce Motion (`defaults read com.apple.universalaccess
 * reduceMotion`) and GNOME's animations switch (`gsettings get org.gnome.desktop.interface enable-animations`), read
 * at launch and every 30 s on a daemon thread, since neither tells a JVM when it changes. Windows has none reachable
 * from the JVM without native code, so it keeps full motion there.
 */
object DesktopMotion {
    /** The command that reads the setting on [os] (the `os.name` property), or null where there is none. */
    fun command(os: String): List<String>? {
        val name = os.lowercase()
        return when {
            "mac" in name -> listOf("defaults", "read", "com.apple.universalaccess", "reduceMotion")
            "linux" in name -> listOf("gsettings", "get", "org.gnome.desktop.interface", "enable-animations")
            else -> null
        }
    }

    /**
     * Whether [output] of [command] on [os] asks for reduced motion: macOS prints 1 when Reduce Motion is on, GNOME
     * prints false when animations are off. Anything else, an unset key included, keeps full motion.
     */
    fun parse(os: String, output: String): Boolean {
        val value = output.trim().lowercase()
        return if ("mac" in os.lowercase()) value == "1" else value == "false"
    }

    fun start() {
        val os = System.getProperty("os.name").orEmpty()
        val command = command(os) ?: return
        Thread {
            var last: Boolean? = null
            while (true) {
                val reduced = read(command)?.let { parse(os, it) } ?: false
                if (reduced != last) {
                    Log.i(TAG, "reduced motion ${if (reduced) "on" else "off"}")
                    last = reduced
                }
                ReducedMotion.enabled = reduced
                try {
                    Thread.sleep(POLL_MILLIS)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.apply {
            name = "reduced-motion"
            isDaemon = true
        }.start()
    }

    /** The command's output, or null when it did not run, failed or hung. */
    private fun read(command: List<String>): String? = try {
        val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val output = process.inputStream.bufferedReader().readText()
        if (process.waitFor(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS) && process.exitValue() == 0) {
            output
        } else {
            process.destroy()
            null
        }
    } catch (_: IOException) {
        null
    }
}
