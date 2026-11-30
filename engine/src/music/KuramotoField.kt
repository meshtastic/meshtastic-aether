package org.meshtastic.aether.music

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Kuramoto coupled phase oscillators in [Double] precision: each oscillator advances at its own natural period and is
 * gently pulled toward its neighbors in proportion to [coupling] and the pairwise link weight. At coupling 0 the
 * oscillators stay completely independent; as coupling rises, linked voices phase-lock organically.
 */
class KuramotoField(private val periodsSeconds: DoubleArray, initialPhases: DoubleArray) {
    val size: Int = periodsSeconds.size

    private val phases = DoubleArray(size) { ((initialPhases[it] % 1.0) + 1.0) % 1.0 * TWO_PI }
    private val scratch = DoubleArray(size)
    private val weights = DoubleArray(size * size) { 1.0 }

    /** Normalized phase in [0, 1) of oscillator [index]. */
    fun phaseOf(index: Int): Double = phases[index] / TWO_PI

    /** Sets the symmetric coupling weight between oscillators [a] and [b] (0 = uncoupled, 1 = full). */
    fun setWeight(a: Int, b: Int, weight: Double) {
        if (a !in 0 until size || b !in 0 until size || a == b) return
        val w = weight.coerceIn(0.0, 1.0)
        weights[a * size + b] = w
        weights[b * size + a] = w
    }

    /**
     * Advances all oscillators by [dtSeconds] with global [coupling] (rad/s) and optional [periodScale] multiplier,
     * invoking [onFire] for every oscillator that completes a cycle.
     */
    fun advance(dtSeconds: Double, coupling: Double, periodScale: Double = 1.0, onFire: (Int) -> Unit = {}) {
        if (dtSeconds <= 0.0 || size == 0) return
        val scale = periodScale.coerceAtLeast(MIN_SCALE)
        val steps = maxOf(1, kotlin.math.ceil(dtSeconds / MAX_SUBSTEP_SECONDS).toInt())
        val h = dtSeconds / steps
        val kNorm = coupling.coerceAtLeast(0.0) / maxOf(1, size)
        repeat(steps) {
            for (i in 0 until size) {
                var pull = 0.0
                if (kNorm > 0.0) {
                    val pi = phases[i]
                    val row = i * size
                    for (j in 0 until size) {
                        if (j != i) pull += weights[row + j] * sin(phases[j] - pi)
                    }
                }
                val omega = TWO_PI / (periodsSeconds[i] * scale)
                scratch[i] = omega + kNorm * pull
            }
            for (i in 0 until size) {
                var next = phases[i] + scratch[i] * h
                while (next >= TWO_PI) {
                    next -= TWO_PI
                    onFire(i)
                }
                if (next < 0.0) next = ((next % TWO_PI) + TWO_PI) % TWO_PI
                phases[i] = next
            }
        }
    }

    /** Global phase coherence r(t) in [0, 1]: 0 is spread out, 1 is phase-locked. */
    fun orderParameter(): Double {
        if (size == 0) return 0.0
        var c = 0.0
        var s = 0.0
        for (i in 0 until size) {
            c += cos(phases[i])
            s += sin(phases[i])
        }
        return hypot(c, s) / size
    }

    private companion object {
        const val TWO_PI = 2.0 * PI
        const val MAX_SUBSTEP_SECONDS = 0.25
        const val MIN_SCALE = 0.1
    }
}
