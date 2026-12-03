package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng

/**
 * Snow that settles: a depth 0..1 on each bough and around the foot of the tree, shared by both views. It gathers
 * quickly to a visible cover, then keeps building slowly for minutes, and a loaded bough now and then lets go of
 * some on its own. The clock is the snowfall clock, which reduced motion slows. A heard node shakes a loaded bough and
 * sends a few clumps down. Allocates nothing after construction.
 */
internal class TreeSnow {
    val bough = FloatArray(BoughTable.COUNT)
    val ground = FloatArray(GROUND_BINS)
    private val boughRate = FloatArray(BoughTable.COUNT)
    private val sinceShed = FloatArray(BoughTable.COUNT)
    private val shedAfter = FloatArray(BoughTable.COUNT)
    private val sheds = IntArray(BoughTable.COUNT)
    private val next = FloatArray(GROUND_BINS)

    val clumpBough = IntArray(CLUMPS)
    val clumpAlong = FloatArray(CLUMPS)
    val clumpAge = FloatArray(CLUMPS) { -1f }
    private var nextClump = 0

    init {
        for (h in 0 until BoughTable.COUNT) {
            boughRate[h] = (RATE_MIN + RATE_SPAN * SceneModel.unit(Rng.mix(RATE_SALT + h))).toFloat()
            shedAfter[h] = shedInterval(h, 0)
        }
    }

    /** Advances by [dSnow] seconds of snowfall. */
    fun step(dSnow: Double) {
        if (dSnow <= 0.0) return
        val d = dSnow.toFloat()
        for (h in 0 until BoughTable.COUNT) {
            bough[h] = (bough[h] + d * boughRate[h] * gain(bough[h], RATE_FAST, RATE_SLOW)).coerceIn(0f, 1f)
            sinceShed[h] += d
            if (sinceShed[h] > shedAfter[h] && bough[h] > SELF_SHED_MIN) {
                shake(h, bough[h] * SELF_SHED_SHARE, SELF_SHED_ALONG)
                sinceShed[h] = 0f
                sheds[h]++
                shedAfter[h] = shedInterval(h, sheds[h])
            }
        }
        val mix = (d * SMOOTH).coerceAtMost(HALF)
        for (i in 0 until GROUND_BINS) {
            val v = ground[i]
            val around = (ground[(i + 1) % GROUND_BINS] + ground[(i + GROUND_BINS - 1) % GROUND_BINS]) * HALF
            next[i] = (v + d * gain(v, GROUND_FAST, GROUND_SLOW) + (around - v) * mix).coerceIn(0f, 1f)
        }
        next.copyInto(ground)
        for (c in 0 until CLUMPS) {
            if (clumpAge[c] >= 0f) {
                clumpAge[c] += d
                if (clumpAge[c] > CLUMP_LIFE) clumpAge[c] = -1f
            }
        }
    }

    /** A node of [strength] 0..1 was heard on [bough]: a loaded bough lets go of some snow and a few clumps. */
    fun shed(bough: Int, along: Float, strength: Float) {
        val depth = this.bough[bough]
        if (depth > SHED_MIN) shake(bough, depth * (1f - SHED_KEEP) * strength.coerceIn(0f, 1f), along)
    }

    private fun shake(bough: Int, amount: Float, along: Float) {
        this.bough[bough] -= amount
        for (n in 0 until CLUMPS_PER_SHED) {
            clumpBough[nextClump] = bough
            clumpAlong[nextClump] = (along - CLUMP_SPREAD * n).coerceIn(CLUMP_MIN_ALONG, 1f)
            clumpAge[nextClump] = 0f
            nextClump = (nextClump + 1) % CLUMPS
        }
    }

    private fun shedInterval(bough: Int, count: Int): Float =
        (SELF_SHED_MIN_S + SELF_SHED_SPAN_S * SceneModel.unit(Rng.mix(SHED_SALT + bough * SHED_STRIDE + count)))
            .toFloat()

    /** Fast to a visible cover below the knee, slow above it. */
    private fun gain(depth: Float, fast: Float, slow: Float): Float =
        (if (depth < KNEE) fast else slow) * (1f - depth)

    companion object {
        const val GROUND_BINS = 48
        const val CLUMPS = 24
        const val CLUMP_LIFE = 1.6f

        /** Share of a loaded bough's snow a full-strength packet leaves behind. */
        const val SHED_KEEP = 0.3f

        /** Depth below which a heard node does not shake a bough. */
        const val SHED_MIN = 0.5f
        private const val CLUMPS_PER_SHED = 3
        private const val CLUMP_SPREAD = 0.18f
        private const val CLUMP_MIN_ALONG = 0.3f
        private const val HALF = 0.5f
        private const val KNEE = 0.55f
        private const val RATE_FAST = 0.07f
        private const val RATE_SLOW = 0.004f
        private const val GROUND_FAST = 0.09f
        private const val GROUND_SLOW = 0.005f
        private const val SMOOTH = 0.8f
        private const val RATE_MIN = 0.6
        private const val RATE_SPAN = 0.6
        private const val RATE_SALT = 7300L
        private const val SHED_SALT = 7500L
        private const val SHED_STRIDE = 97
        private const val SELF_SHED_MIN = 0.75f
        private const val SELF_SHED_SHARE = 0.5f
        private const val SELF_SHED_ALONG = 0.8f
        private const val SELF_SHED_MIN_S = 180.0
        private const val SELF_SHED_SPAN_S = 360.0
    }
}
