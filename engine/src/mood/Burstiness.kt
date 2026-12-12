package org.meshtastic.aether.mood

import kotlin.math.sqrt

/**
 * How clumped the mesh's packets arrive: the coefficient of variation of the gaps between packets over the last
 * 10 minutes, kept in a fixed ring. Real meshes sit near a Poisson stream (CV 1, measured median 0.88, p10 0.64, p90
 * 1.31), so CV 0.6 reads 0 (an even drip), 1.0 reads 0.5 (random arrivals) and 1.4 reads 1 (clumped).
 */
internal class Burstiness {
    private val gaps = DoubleArray(CAPACITY)
    private val stamps = LongArray(CAPACITY) { Long.MIN_VALUE }
    private var next = 0
    private var lastMillis = Long.MIN_VALUE

    fun onPacket(atMillis: Long) {
        val last = lastMillis
        if (last != Long.MIN_VALUE && atMillis < last) return
        lastMillis = atMillis
        if (last == Long.MIN_VALUE) return
        gaps[next] = (atMillis - last) / MS_PER_SECOND
        stamps[next] = atMillis
        next = (next + 1) % CAPACITY
    }

    /** The link dropped: the silence until the next packet is ours, not the mesh's, so it is not a gap. */
    fun breakGap() {
        lastMillis = Long.MIN_VALUE
    }

    fun read(now: Long): MoodSignal {
        var n = 0
        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until CAPACITY) {
            if (stamps[i] == Long.MIN_VALUE || now - stamps[i] > WINDOW_MS) continue
            n++
            sum += gaps[i]
            sumSq += gaps[i] * gaps[i]
        }
        if (n < MIN_GAPS || sum <= 0.0) return MoodSignal.NEUTRAL
        val mean = sum / n
        val cv = sqrt(maxOf(0.0, sumSq / n - mean * mean)) / mean
        return MoodSignal(clamp01((cv - CV_EVEN) / (CV_CLUMPED - CV_EVEN)), ramp(n.toDouble(), FULL_GAPS))
    }

    private companion object {
        const val CAPACITY = 128
        const val WINDOW_MS = 10 * 60_000L
        const val MIN_GAPS = 8
        const val FULL_GAPS = 32.0
        const val MS_PER_SECOND = 1000.0
        const val CV_EVEN = 0.6
        const val CV_CLUMPED = 1.4
    }
}
