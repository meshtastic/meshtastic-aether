package org.meshtastic.aether.visual

import kotlin.math.ceil
import kotlin.math.round

private const val TENTHS_PER_UNIT = 10

/** One window of frame timing: [frames] timestamps seen, [fps] over the window, [p95Ms] and [worstMs] frame times. */
class FrameReport(val frames: Int, val fps: Double, val p95Ms: Double, val worstMs: Double) {
    /** The log fragment, for example `fps=58.9 p95ms=17.9 worst=41.2`. */
    fun format(): String = "fps=${tenths(fps)} p95ms=${tenths(p95Ms)} worst=${tenths(worstMs)}"

    private fun tenths(v: Double): String {
        val t = round(v * TENTHS_PER_UNIT).toLong()
        return "${t / TENTHS_PER_UNIT}.${t % TENTHS_PER_UNIT}"
    }
}

/**
 * Frame timing for one window, recorded from the render loop without allocating. [record] takes a frame's timestamp
 * in nanoseconds; [takeReport] summarises the window and starts a new one.
 *
 * With n timestamps there are n-1 frame times, fewer across a [restart]. fps is the frame times divided by their
 * summed span, which is the span from first to last timestamp when nothing restarted. p95 is the nearest-rank
 * percentile: sort the frame times ascending and take the one at 1-based rank ceil(0.95 * count).
 * Worst is the largest frame time. At most [CAPACITY] frame times are kept; beyond that the oldest are overwritten.
 *
 * [record] runs on the render thread and [takeReport] on another; a report taken mid-frame can be off by one frame,
 * which is acceptable for a log line.
 */
class FrameStats {
    private val deltas = LongArray(CAPACITY)
    private var count = 0
    private var intervals = 0
    private var spanNanos = 0L
    private var lastNanos = 0L
    private var running = false
    private var frames = 0

    fun record(nowNanos: Long) {
        if (running) {
            val delta = nowNanos - lastNanos
            deltas[intervals % CAPACITY] = delta
            intervals++
            spanNanos += delta
            if (count < CAPACITY) count++
        }
        lastNanos = nowNanos
        running = true
        frames++
    }

    /** The next timestamp starts a new run, with no frame time back to one another clock may have read. */
    fun restart() {
        running = false
    }

    /** The window since the last call, then a reset; null when fewer than two frames were recorded. */
    fun takeReport(): FrameReport? {
        val n = count
        val total = frames
        val timed = intervals
        val span = spanNanos
        frames = 0
        count = 0
        intervals = 0
        spanNanos = 0L
        running = false
        if (n < 1 || span <= 0L) return null
        val sorted = deltas.copyOf(n)
        sorted.sort()
        val rank = ceil(P95 * n).toInt().coerceIn(1, n)
        return FrameReport(
            frames = total,
            fps = timed * NANOS_PER_SECOND / span,
            p95Ms = sorted[rank - 1] / NANOS_PER_MS,
            worstMs = sorted[n - 1] / NANOS_PER_MS,
        )
    }

    private companion object {
        const val CAPACITY = 16_384
        const val P95 = 0.95
        const val NANOS_PER_MS = 1_000_000.0
        const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
