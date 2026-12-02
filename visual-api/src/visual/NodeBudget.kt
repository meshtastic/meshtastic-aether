package org.meshtastic.aether.visual

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.NodeAllowance

/**
 * Finds how many orbs this device draws at its full frame rate and publishes it as the [NodeAllowance], so a broker's
 * window grows on a phone with headroom and stops where frames start to slip. Every [WINDOW_NANOS] it looks at the
 * frames just drawn: when almost none ran past one and a half refresh periods and the scene is near the allowance, the
 * allowance grows by a quarter; when many did in two windows running, it drops to just under the orbs on screen, never
 * below the floor. One slow window is a burst of packets (a reconnect delivers hundreds at once), not a device that
 * can't keep up.
 *
 * The refresh period is the display's, when the render loop reports its refresh rate: a 120 Hz phone is judged against
 * 8.3 ms frames, so the allowance grows only while it holds 120 fps and shrinks once frames fall back to 60. With no
 * reported rate the period is guessed as the window's tenth-percentile frame time, the vsync a frame hits when it has
 * room, and never longer than a 60 Hz frame: a device that only ever manages 30 fps is slow, not a 30 Hz screen, and
 * stays at the floor.
 */
internal class NodeBudget(private val publish: (Int) -> Unit = { NodeAllowance.nodes = it }) {
    private val deltas = LongArray(MAX_FRAMES)
    private var count = 0
    private var lastNanos = Long.MIN_VALUE
    private var windowStart = Long.MIN_VALUE
    private var allowance = NodeAllowance.FLOOR
    private var refreshHz = 0f

    /** Judged windows in a row with too many slow frames. */
    private var slowWindows = 0

    /** The allowance as last published. */
    val nodes: Int get() = allowance

    /** The next frame starts a new run, as after a pause or handover, with no frame time back to another clock's. */
    fun restart() {
        lastNanos = Long.MIN_VALUE
        windowStart = Long.MIN_VALUE
        count = 0
        slowWindows = 0
    }

    /**
     * Takes a frame drawn at [nowNanos] with [orbs] on screen, on a display refreshing at [refreshHz], or 0 when the
     * loop cannot tell.
     */
    fun record(nowNanos: Long, orbs: Int, refreshHz: Float = 0f) {
        this.refreshHz = refreshHz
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
        val hz = refreshHz
        val period = if (hz in MIN_HZ..MAX_HZ) {
            (NANOS_PER_SECOND / hz).toLong()
        } else {
            deltas[count / TENTH].coerceIn(MIN_PERIOD_NANOS, MAX_PERIOD_NANOS)
        }
        val late = period * LATE_PERIODS
        var slow = 0
        for (i in 0 until count) if (deltas[i] > late) slow++
        val share = slow.toDouble() / count
        slowWindows = if (share >= SHRINK_SHARE) slowWindows + 1 else 0
        val next = when {
            slowWindows >= SHRINK_AFTER -> (minOf(allowance, orbs) * SHRINK_TO).toInt().also { slowWindows = 0 }
            share >= SHRINK_SHARE -> allowance
            share <= GROW_SHARE && orbs >= allowance * NEAR_FULL -> (allowance * GROWTH).toInt()
            else -> allowance
        }.coerceAtLeast(NodeAllowance.FLOOR)
        if (next != allowance) {
            val periodMs = period / NANOS_PER_MILLI
            Log.i(TAG, "allowance $allowance -> $next orbs=$orbs periodMs=$periodMs hz=$hz slow=$slow/$count")
            allowance = next
            publish(next)
        }
    }

    private companion object {
        const val TAG = "budget"
        const val NANOS_PER_MILLI = 1_000_000.0
        const val WINDOW_NANOS = 2_000_000_000L
        const val PAUSE_NANOS = 1_000_000_000L
        const val MAX_FRAMES = 1024
        const val MIN_FRAMES = 30
        const val TENTH = 10

        /** 240 Hz: a frame time below this is a timing hiccup, not a refresh period. */
        const val MIN_PERIOD_NANOS = 4_000_000L
        const val MAX_PERIOD_NANOS = 16_666_667L
        const val LATE_PERIODS = 1.5

        /** The range of reported refresh rates taken as real; anything outside it falls back to the guess. */
        const val MIN_HZ = 23f
        const val MAX_HZ = 250f
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val GROW_SHARE = 0.03
        const val SHRINK_SHARE = 0.15
        const val SHRINK_AFTER = 2
        const val NEAR_FULL = 0.9
        const val GROWTH = 1.25
        const val SHRINK_TO = 0.9
    }
}
