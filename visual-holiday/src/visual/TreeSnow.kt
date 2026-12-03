package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng

/**
 * Snow that settles: a depth 0..1 on each bough and around the foot of the tree, shared by both views. Depth gains
 * while snow falls and melts slowly, so it builds and then holds; the clock is the snowfall clock, which reduced motion
 * slows and a turn scale of zero stops. A heard node shakes its bough and sends a few clumps down. Allocates nothing
 * after construction.
 */
internal class TreeSnow {
    val bough = FloatArray(BoughTable.COUNT)
    val ground = FloatArray(GROUND_BINS)
    private val boughRate = FloatArray(BoughTable.COUNT)
    private val next = FloatArray(GROUND_BINS)

    val clumpBough = IntArray(CLUMPS)
    val clumpAlong = FloatArray(CLUMPS)
    val clumpAge = FloatArray(CLUMPS) { -1f }
    private var nextClump = 0

    init {
        for (h in 0 until BoughTable.COUNT) {
            boughRate[h] = (RATE_MIN + RATE_SPAN * SceneModel.unit(Rng.mix(RATE_SALT + h))).toFloat()
        }
    }

    /** Advances by [dSnow] seconds of snowfall. */
    fun step(dSnow: Double) {
        if (dSnow <= 0.0) return
        val d = dSnow.toFloat()
        for (h in 0 until BoughTable.COUNT) {
            val v = bough[h]
            bough[h] = (v + d * (RATE * boughRate[h] * (1f - v) - MELT * v)).coerceIn(0f, 1f)
        }
        val mix = (d * SMOOTH).coerceAtMost(HALF)
        for (i in 0 until GROUND_BINS) {
            val v = ground[i]
            val around = (ground[(i + 1) % GROUND_BINS] + ground[(i + GROUND_BINS - 1) % GROUND_BINS]) * HALF
            next[i] = (v + d * (GROUND_RATE * (1f - v) - MELT * v) + (around - v) * mix).coerceIn(0f, 1f)
        }
        next.copyInto(ground)
        for (c in 0 until CLUMPS) {
            if (clumpAge[c] >= 0f) {
                clumpAge[c] += d
                if (clumpAge[c] > CLUMP_LIFE) clumpAge[c] = -1f
            }
        }
    }

    /** Shakes snow off [bough] at [along] its length and launches a few clumps. */
    fun shed(bough: Int, along: Float) {
        this.bough[bough] *= SHED_KEEP
        for (n in 0 until CLUMPS_PER_SHED) {
            clumpBough[nextClump] = bough
            clumpAlong[nextClump] = (along - CLUMP_SPREAD * n).coerceIn(CLUMP_MIN_ALONG, 1f)
            clumpAge[nextClump] = 0f
            nextClump = (nextClump + 1) % CLUMPS
        }
    }

    companion object {
        const val GROUND_BINS = 48
        const val CLUMPS = 24
        const val CLUMP_LIFE = 1.6f
        const val SHED_KEEP = 0.3f
        private const val CLUMPS_PER_SHED = 3
        private const val CLUMP_SPREAD = 0.18f
        private const val CLUMP_MIN_ALONG = 0.3f
        private const val HALF = 0.5f
        private const val RATE = 0.06f
        private const val GROUND_RATE = 0.08f
        private const val MELT = 0.02f
        private const val SMOOTH = 0.8f
        private const val RATE_MIN = 0.6
        private const val RATE_SPAN = 0.6
        private const val RATE_SALT = 7300L
    }
}
