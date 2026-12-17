package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.sqrt

/**
 * Ornament core size multiplier for [count] ornaments over a tree of [area]: sizes the cores so together they cover
 * about [COVERAGE] of it however many nodes there are, shrinking a crowd below the base radius [r0] and letting a
 * handful grow into baubles up to [MAX_GROWTH] times it.
 */
internal fun ornamentScale(count: Int, area: Float, r0: Float): Float {
    if (count <= 0) return 1f
    return minOf(MAX_GROWTH, sqrt(COVERAGE * area / (PI.toFloat() * count * r0 * r0)))
}

private const val COVERAGE = 0.18f

/** Largest size multiplier a sparse mesh's ornaments grow to. */
internal const val MAX_GROWTH = 2.5f

/**
 * Picks which ornaments get a soft halo: exactly the [BUDGET] with the highest glow (ties at the cut share what is
 * left), the rest draw as crisp points. The scratch grows with the ornament count and is otherwise reused.
 */
internal class HaloGate {
    private var scratch = FloatArray(INITIAL)
    private var cut = NONE
    private var tieQuota = 0

    /** Ranks [count] ornaments by [glow] for this frame; every one is admitted while there are at most [BUDGET]. */
    fun begin(glow: FloatArray, count: Int) {
        tieQuota = 0
        if (count <= BUDGET) {
            cut = NONE
            return
        }
        if (scratch.size < count) scratch = FloatArray(count)
        glow.copyInto(scratch, 0, 0, count)
        cut = select(count, count - BUDGET)
        var above = 0
        for (i in 0 until count) if (glow[i] > cut) above++
        tieQuota = BUDGET - above
    }

    /** Whether an ornament of [glow] gets a halo; call once per ornament after [begin]. */
    fun admits(glow: Float): Boolean = when {
        glow > cut -> true

        glow == cut && tieQuota > 0 -> {
            tieQuota--
            true
        }

        else -> false
    }

    /** The value at sorted index [k] of the first [count] scratch entries, by quickselect. */
    private fun select(count: Int, k: Int): Float {
        var lo = 0
        var hi = count - 1
        while (lo < hi) {
            val pivot = scratch[(lo + hi) ushr 1]
            var i = lo
            var j = hi
            while (i <= j) {
                while (scratch[i] < pivot) i++
                while (scratch[j] > pivot) j--
                if (i <= j) {
                    val t = scratch[i]
                    scratch[i] = scratch[j]
                    scratch[j] = t
                    i++
                    j--
                }
            }
            if (k <= j) {
                hi = j
            } else if (k >= i) {
                lo = i
            } else {
                return scratch[k]
            }
        }
        return scratch[k]
    }

    companion object {
        const val BUDGET = 300
        private const val INITIAL = 512
        private const val NONE = -1f
    }
}
