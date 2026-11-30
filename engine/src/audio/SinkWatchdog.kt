package org.meshtastic.aether.audio

/**
 * Notices an output that has stopped taking audio: the count of frames the sink has pulled from its renderer stays
 * put for [stallMillis]. A sound card that hangs, an output thread that died after a failed write, or a clock thread
 * that stopped all freeze that count, while the playback clock of a sink that keeps wall time would carry on. An
 * install's launcher or service manager restarts the app on the exit that follows.
 */
class SinkWatchdog(private val stallMillis: Long = STALL_MILLIS) {
    private var lastFrames = NOT_SEEN
    private var lastProgressMillis = 0L

    /**
     * True once [frames], the frames pulled so far, has not moved for [stallMillis] by [nowMillis], a monotonic clock.
     * The first look only starts the count, so a sink that never pulls a frame is caught [stallMillis] after it.
     */
    fun stalled(frames: Long, nowMillis: Long): Boolean {
        if (frames != lastFrames) {
            lastFrames = frames
            lastProgressMillis = nowMillis
            return false
        }
        return nowMillis - lastProgressMillis >= stallMillis
    }

    companion object {
        /**
         * Long enough to ride out a garbage collection, a device switch or a busy machine; short enough that a room
         * is not silent for long before the restart.
         */
        const val STALL_MILLIS = 10_000L

        /** How often an engine looks. */
        const val CHECK_MILLIS = 1_000L

        private const val NOT_SEEN = Long.MIN_VALUE
    }
}
