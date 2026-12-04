package org.meshtastic.aether.fireplace

import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val SINES = 5
private const val LOW_HZ = 0.04
private const val HIGH_HZ = 0.4
private const val DEPTH = 0.5
private const val TWO_PI = 2 * PI

/**
 * The fire's slow random activity: a few incommensurate sines (0.04 to 0.4 Hz) summed, offset and squared so it is
 * never negative and averages one, which swells and lulls the crackle rate. A pure function of time, so overlapping
 * lookahead windows agree on it.
 */
internal class HearthActivity(rng: Rng) {
    private val hz = DoubleArray(SINES) { LOW_HZ * (HIGH_HZ / LOW_HZ).pow(rng.nextDouble()) }
    private val phase = DoubleArray(SINES) { TWO_PI * rng.nextDouble() }

    /** The most [at] can return, for thinning. */
    val max: Double = (1.0 + DEPTH * sqrt(2.0 * SINES)).let { it * it / (1.0 + DEPTH * DEPTH) }

    /** The activity [seconds] in, mean one. */
    fun at(seconds: Double): Double {
        var g = 0.0
        for (k in 0 until SINES) g += sin(TWO_PI * hz[k] * seconds + phase[k])
        g /= sqrt(SINES / 2.0)
        val m = 1.0 + DEPTH * g
        return m * m / (1.0 + DEPTH * DEPTH)
    }
}
