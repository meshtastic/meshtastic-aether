package org.meshtastic.aether.visual

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.NodeAllowance

/**
 * Finds how many orbs this device draws without slowing down and publishes it as the [NodeAllowance], so a broker's
 * window grows while the device keeps its pace and stops where more orbs start to cost frames. Every [WINDOW_NANOS]
 * it looks at the frames just drawn against the device's own pace: when almost none ran past one and a half times that
 * pace and the scene is near the allowance, the allowance grows by a quarter; when many did in two windows running, it
 * drops to just under the orbs on screen, never below the floor. One slow window is
 * a burst of packets (a reconnect delivers hundreds at once), not a device that can't keep up.
 *
 * The pace is the slowest frame the device draws as a matter of course (the ninetieth percentile), the lowest seen at
 * this refresh rate with the scene near the allowance, and never faster than the display refreshes. So a TV that draws
 * every frame on alternate vsyncs at any orb count grows against its own 30 fps, while a phone that holds 120 fps and
 * falls to 60 as orbs pile up shrinks. A nearly empty scene never sets the pace, since it draws faster than any loaded
 * one, and a new refresh rate (a display that idles to a lower one) measures the pace again.
 *
 * The refresh period is the display's, when the render loop reports its refresh rate. With no reported rate the
 * period is guessed as the window's tenth-percentile frame time, the vsync a frame hits when it has room, and never
 * longer than a 60 Hz frame.
 */
internal class NodeBudget(private val publish: (Int) -> Unit = { NodeAllowance.nodes = it }) {
    private val deltas = LongArray(MAX_FRAMES)
    private var count = 0
    private var lastNanos = Long.MIN_VALUE
    private var windowStart = Long.MIN_VALUE
    private var allowance = NodeAllowance.FLOOR
    private var refreshHz = 0f

    /** The fewest orbs on screen in the window being gathered, so a window that started near empty is not loaded. */
    private var windowOrbs = Int.MAX_VALUE

    /** Judged windows in a row with too many slow frames. */
    private var slowWindows = 0

    /** The device's pace with the scene loaded, and the refresh period it was measured at; 0 until measured. */
    private var pace = 0L
    private var paceRefresh = 0L

    /** The allowance as last published. */
    val nodes: Int get() = allowance

    /** The next frame starts a new run, as after a pause or handover, with no frame time back to another clock's. */
    fun restart() {
        lastNanos = Long.MIN_VALUE
        windowStart = Long.MIN_VALUE
        windowOrbs = Int.MAX_VALUE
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
            windowOrbs = orbs
            return
        }
        if (count < MAX_FRAMES) deltas[count++] = nowNanos - last
        windowOrbs = minOf(windowOrbs, orbs)
        if (nowNanos - windowStart >= WINDOW_NANOS) {
            judge(orbs)
            count = 0
            windowStart = nowNanos
            windowOrbs = orbs
        }
    }

    private fun judge(orbs: Int) {
        if (count < MIN_FRAMES) return
        deltas.sort(0, count)
        val refresh = refreshPeriod()
        updatePace(maxOf(deltas[count * NINETIETH / PERCENT], refresh), refresh)
        if (pace == 0L) return
        val late = pace * LATE_PACES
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
            val paceMs = pace / NANOS_PER_MILLI
            Log.i(TAG, "allowance $allowance -> $next orbs=$orbs paceMs=$paceMs hz=$refreshHz slow=$slow/$count")
            allowance = next
            publish(next)
        }
    }

    /**
     * Takes [windowPace] as the pace when it is the quickest yet with the scene loaded; a nearly empty scene draws
     * faster than any loaded one, so only a window spent near the allowance counts. A new [refresh] starts over.
     */
    private fun updatePace(windowPace: Long, refresh: Long) {
        if (paceRefresh != 0L && kotlin.math.abs(refresh - paceRefresh) > paceRefresh * REFRESH_MOVED) pace = 0L
        val loaded = windowOrbs >= allowance * NEAR_FULL
        if (loaded && (pace == 0L || windowPace < pace)) {
            pace = windowPace
            paceRefresh = refresh
        }
    }

    /** The display's refresh period when reported, else the guess from this window's quick frames. */
    private fun refreshPeriod(): Long {
        val hz = refreshHz
        return if (hz in MIN_HZ..MAX_HZ) {
            (NANOS_PER_SECOND / hz).toLong()
        } else {
            deltas[count / TENTH].coerceIn(MIN_PERIOD_NANOS, MAX_PERIOD_NANOS)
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
        const val NINETIETH = 90
        const val PERCENT = 100

        /** 240 Hz: a frame time below this is a timing hiccup, not a refresh period. */
        const val MIN_PERIOD_NANOS = 4_000_000L
        const val MAX_PERIOD_NANOS = 16_666_667L
        const val LATE_PACES = 1.5

        /** A refresh period that moves by more than this share is a new rate, and the pace is measured again. */
        const val REFRESH_MOVED = 0.1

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
