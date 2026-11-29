package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.NodeAllowance

/**
 * Finds how many orbs this device draws at its full frame rate and publishes it as the [NodeAllowance], so a broker's
 * window grows on a phone with headroom and stops where frames start to slip. Every [WINDOW_NANOS] it looks at the
 * frames just drawn: when almost none ran past one and a half refresh periods and the scene is near the allowance, the
 * allowance grows by a quarter; when many did, it drops to just under the orbs on screen, never below the floor.
 *
 * The refresh period is the shortest tenth-percentile frame time seen this session, the vsync a frame hits when it
 * has room, and never longer than a 60 Hz frame: a device that only ever manages 30 fps is slow, not a 30 Hz screen,
 * and stays at the floor.
 */
internal class NodeBudget(private val publish: (Int) -> Unit = { NodeAllowance.nodes = it }) {
    private val deltas = LongArray(MAX_FRAMES)
    private var count = 0
    private var lastNanos = Long.MIN_VALUE
    private var windowStart = Long.MIN_VALUE
    private var allowance = NodeAllowance.FLOOR

    /** The allowance as last published. */
    val nodes: Int get() = allowance

    /** The next frame starts a new run, as after a pause, with no frame time back to another clock's. */
    fun restart() {
        lastNanos = Long.MIN_VALUE
    }

    /** Takes a frame drawn at [nowNanos] with [orbs] on screen. */
    fun record(nowNanos: Long, orbs: Int) {
        val last = lastNanos
        lastNanos = nowNanos
        if (last == Long.MIN_VALUE || nowNanos - last > PAUSE_NANOS) {
            // The first frame, or the first after the app was away: no frame time to judge.
            count = 0
            windowStart = nowNanos
            return
        }
        if (count < MAX_FRAMES) deltas[count++] = nowNanos - last
        if (nowNanos - windowStart >= WINDOW_NANOS) {
            judge(orbs)
            count = 0
            windowStart = nowNanos
        }
    }

    private fun judge(orbs: Int) {
        if (count < MIN_FRAMES) return
        deltas.sort(0, count)
        val period = deltas[count / TENTH].coerceIn(MIN_PERIOD_NANOS, MAX_PERIOD_NANOS)
        val late = period * LATE_PERIODS
        var slow = 0
        for (i in 0 until count) if (deltas[i] > late) slow++
        val share = slow.toDouble() / count
        val next = when {
            share >= SHRINK_SHARE -> (orbs * SHRINK_TO).toInt()
            share <= GROW_SHARE && orbs >= allowance * NEAR_FULL -> (allowance * GROWTH).toInt()
            else -> allowance
        }.coerceAtLeast(NodeAllowance.FLOOR)
        if (next != allowance) {
            allowance = next
            publish(next)
        }
    }

    private companion object {
        const val WINDOW_NANOS = 2_000_000_000L
        const val PAUSE_NANOS = 1_000_000_000L
        const val MAX_FRAMES = 1024
        const val MIN_FRAMES = 30
        const val TENTH = 10

        /** 240 Hz: a frame time below this is a timing hiccup, not a refresh period. */
        const val MIN_PERIOD_NANOS = 4_000_000L
        const val MAX_PERIOD_NANOS = 16_666_667L
        const val LATE_PERIODS = 1.5
        const val GROW_SHARE = 0.03
        const val SHRINK_SHARE = 0.15
        const val NEAR_FULL = 0.9
        const val GROWTH = 1.25
        const val SHRINK_TO = 0.9
    }
}
