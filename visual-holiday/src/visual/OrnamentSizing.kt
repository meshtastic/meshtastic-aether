package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Ornament core size multiplier 0..1 for [count] ornaments over a tree of [area]: shrinks the cores so together they
 * cover about [COVERAGE] of it however many nodes there are, never growing past the base radius [r0].
 */
internal fun ornamentScale(count: Int, area: Float, r0: Float): Float {
    if (count <= 0) return 1f
    return minOf(1f, sqrt(COVERAGE * area / (PI.toFloat() * count * r0 * r0)))
}

private const val COVERAGE = 0.18f

/** Picks which ornaments get a soft halo: only about [BUDGET] with the highest glow, the rest draw as crisp points. */
internal class HaloGate {
    private val bins = IntArray(BINS)

    /** The glow at or above which an ornament of [glow] 0..1 (of [count]) gets a halo; 0 when all may. */
    fun threshold(glow: FloatArray, count: Int): Float {
        if (count <= BUDGET) return 0f
        bins.fill(0)
        for (i in 0 until count) {
            bins[(glow[i].coerceIn(0f, 1f) * (BINS - 1)).toInt()]++
        }
        var above = 0
        var bin = BINS - 1
        while (bin > 0 && above + bins[bin] < BUDGET) {
            above += bins[bin]
            bin--
        }
        return bin.toFloat() / (BINS - 1)
    }

    companion object {
        const val BUDGET = 300
        private const val BINS = 32
    }
}
