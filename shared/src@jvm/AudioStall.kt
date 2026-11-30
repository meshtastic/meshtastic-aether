package org.meshtastic.aether

import kotlin.system.exitProcess

/** The status a desktop run exits with when its audio output stalls, for a service manager's restart rule. */
const val EXIT_AUDIO_STALLED = 3

/** How long the shutdown hooks get before the process is halted: a hook that stops a hung sound card can hang too. */
private const val HALT_AFTER_MILLIS = 5_000L

/**
 * Ends the process with [EXIT_AUDIO_STALLED], so systemd or a launcher restarts Aether. The exit runs on its own
 * thread: the caller is a coroutine the headless shutdown hook waits on, and `exitProcess` never returns to let it
 * finish.
 */
fun exitOnAudioStall() {
    Thread({ exitProcess(EXIT_AUDIO_STALLED) }, "aether-stall-exit").start()
    Thread({
        Thread.sleep(HALT_AFTER_MILLIS)
        Runtime.getRuntime().halt(EXIT_AUDIO_STALLED)
    }, "aether-stall-halt").apply {
        isDaemon = true
        start()
    }
}
