package org.meshtastic.aether.visual

/**
 * The frame log's [stats] and the [NodeBudget], fed by one render loop at a time: the flat scene ([FLAT]) or the
 * spatial view drawing now. While a spatial view draws, its frames are the ones timed, since they are what the device
 * is busy with and a covered window may keep the flat loop ticking. A change of loop starts the timing afresh, because
 * two loops need not read the same clock.
 */
class FrameTiming internal constructor(internal val budget: NodeBudget = NodeBudget()) {
    val stats = FrameStats()
    private var timed: Any = FLAT

    /**
     * Takes a frame [loop] drew at [nowNanos] with [orbs] on screen, on a display refreshing at [refreshHz] (0 when
     * the loop cannot tell); a flat frame is dropped while a view draws. While [switching] a visual handover is
     * running, so the frame counts toward [stats] without steering [budget].
     */
    fun record(nowNanos: Long, loop: Any, orbs: Int, refreshHz: Float = 0f, switching: Boolean = false) {
        if (loop !== timed) {
            if (loop === FLAT) return
            switchTo(loop)
        }
        stats.record(nowNanos)
        if (switching) budget.restart() else budget.record(nowNanos, orbs, refreshHz)
    }

    /** Gives the timing back to the flat scene once [loop], a spatial view, stops drawing. */
    fun end(loop: Any) {
        if (loop === timed) switchTo(FLAT)
    }

    private fun switchTo(loop: Any) {
        timed = loop
        stats.restart()
        budget.restart()
    }

    companion object {
        /** The flat scene's render loop. */
        val FLAT: Any = Any()
    }
}
