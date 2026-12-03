package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.round
import kotlin.math.sqrt

/**
 * The tree's one bough table, in tree-normalized units: height `t` runs 0 at the leader tip to 1 at the lowest tips and
 * radius 0..1 is a share of the widest reach. Both views draw the boughs and hang ornaments from these same numbers.
 * Whorl `k` has [PER_WHORL] boughs, each starting on the spine and drooping to a tip on the silhouette
 * [TreeProfile.widthAt]; alternate whorls are offset by half a step and each whorl overlaps the one above.
 */
internal object BoughTable {
    const val WHORLS = 10
    const val PER_WHORL = 9
    const val COUNT = WHORLS * PER_WHORL

    private const val TWO_PI = 2.0 * PI
    private const val HALF = 0.5
    private const val CAPACITY_SCALE = 4.0
    private const val BASE_DROOP = 0.035
    private const val WIDTH_DROOP = 0.09
    private const val TIP_JITTER = 0.08
    private const val TIP_SALT = 7100L
    private const val SHADE_SALT = 7200L
    private const val STAGGER = 1.2
    private const val STAGGER_SALT = 7400L
    private const val OUTWARD = 1.3f
    private const val CURVE = 0.3f

    /** Largest share of the silhouette a bough tip reaches. */
    const val MAX_TIP_SHARE = 1f + TIP_JITTER.toFloat()

    /** Height where whorl k's boughs end, at the silhouette. */
    val tipT = FloatArray(WHORLS)

    /** Height where each bough leaves the spine, staggered within its whorl. */
    val attachT = FloatArray(COUNT)

    /** Radius of each bough's tip, indexed by [bough]. */
    val tipR = FloatArray(COUNT)

    /** 0..1 pine shade of each bough. */
    val shade = FloatArray(COUNT)

    init {
        for (k in 0 until WHORLS) {
            val tip = (k + 1.0) / WHORLS
            tipT[k] = tip.toFloat()
            for (i in 0 until PER_WHORL) {
                val h = bough(k, i)
                val jitter = 2.0 * SceneModel.unit(Rng.mix(TIP_SALT + h)) - 1.0
                val stagger = 1.0 + STAGGER * (SceneModel.unit(Rng.mix(STAGGER_SALT + h)) - HALF)
                attachT[h] = (tip - (BASE_DROOP + WIDTH_DROOP * TreeProfile.widthAt(tip)) * stagger).toFloat()
                tipR[h] = (TreeProfile.widthAt(tip) * (1.0 + TIP_JITTER * jitter)).toFloat()
                shade[h] = SceneModel.unit(Rng.mix(SHADE_SALT + h)).toFloat()
            }
        }
    }

    fun bough(whorl: Int, i: Int): Int = whorl * PER_WHORL + i

    /** Bearing of bough [i] in whorl [k], radians clockwise from north. */
    fun angle(k: Int, i: Int): Double = (i + HALF * (k and 1)) * TWO_PI / PER_WHORL

    /** The whorl a tier (0 crown .. 1 base) hangs from. */
    fun whorlOf(tier: Double): Int = floor(tier * WHORLS).toInt().coerceIn(0, WHORLS - 1)

    /** The bough of whorl [k] nearest [bearing]. */
    fun nearest(k: Int, bearing: Double): Int {
        val step = bearing.mod(TWO_PI) / (TWO_PI / PER_WHORL) - HALF * (k and 1)
        return bough(k, round(step).toInt().mod(PER_WHORL))
    }

    /** Height of [bough] at [f] of its length: drops quickly, then levels toward the tip. */
    fun heightAt(bough: Int, f: Float): Float {
        val attach = attachT[bough]
        return attach + (tipT[bough / PER_WHORL] - attach) * (OUTWARD * f - CURVE * f * f)
    }

    /** Tier 0 crown .. 1 base of rank fraction [u] 0..1 when whorl k holds a share proportional to k + 1. */
    fun tierOfRank(u: Double): Double {
        val s = (-1.0 + sqrt(1.0 + CAPACITY_SCALE * u.coerceIn(0.0, 1.0) * WHORLS * (WHORLS + 1))) * HALF
        return s / WHORLS
    }
}
