package org.meshtastic.aether.music

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** SplitMix64: small, seedable and identical on every target. */
class Rng(seed: Long) {
    private var state = seed

    fun nextLong(): Long {
        state += GOLDEN
        return mix(state)
    }

    /** Uniform in [0, 1). */
    fun nextDouble(): Double = unitDouble(nextLong())

    /** Uniform in [-0.5, 0.5): a draw centered on zero. */
    fun centered(): Double = nextDouble() - MIDPOINT

    fun nextInt(bound: Int): Int = (nextDouble() * bound).toInt().coerceAtMost(bound - 1)

    fun range(lo: Double, hi: Double): Double = lo + (hi - lo) * nextDouble()

    companion object {
        private val GOLDEN = 0x9E3779B97F4A7C15UL.toLong()
        private val M1 = 0xBF58476D1CE4E5B9UL.toLong()
        private val M2 = 0x94D049BB133111EBUL.toLong()

        /** Significand bits of a Double: the most a uniform draw in [0, 1) can use. */
        private const val SIGNIFICAND_BITS = 53
        private const val MIDPOINT = 0.5

        /** The top 53 bits of [bits] as a uniform double in [0, 1). */
        fun unitDouble(bits: Long): Double =
            (bits ushr (Long.SIZE_BITS - SIGNIFICAND_BITS)) * (1.0 / (1L shl SIGNIFICAND_BITS))

        /** SplitMix64's finalizer (Steele, Lea and Flood 2014). */
        fun mix(x: Long): Long {
            var z = x
            z = (z xor (z ushr MIX_SHIFT_1)) * M1
            z = (z xor (z ushr MIX_SHIFT_2)) * M2
            return z xor (z ushr MIX_SHIFT_3)
        }

        private const val MIX_SHIFT_1 = 30
        private const val MIX_SHIFT_2 = 27
        private const val MIX_SHIFT_3 = 31

        /** An independent stream derived from [seed] and a stream number. */
        fun stream(seed: Long, n: Int): Rng = Rng(mix(seed + GOLDEN * (n + 1)))
    }
}

/**
 * Voss-McCartney 1/f (pink noise) generator: sums [octaves] uniform streams updated on binary bit flips, then maps
 * the Irwin-Hall sum through a normal CDF so its marginal distribution is uniform on [0, 1) (every discrete bucket
 * appears equally often) while keeping 1/f correlation across steps, with no per-call allocation.
 */
class PinkNoise(seed: Long, private val octaves: Int = DEFAULT_OCTAVES) {
    private val rng = Rng(seed)
    private val rows = DoubleArray(octaves) { rng.nextDouble() }
    private var runningSum = rows.sum()
    private var counter = 0L
    private val invSigmaSqrt2 = sqrt(6.0 / octaves)

    /** Next 1/f sample with uniform marginal in [0, 1). */
    fun nextDouble(): Double {
        counter++
        var diff = counter xor (counter - 1L)
        var k = 0
        while (k < octaves && diff != 0L) {
            if ((diff and 1L) != 0L) {
                val next = rng.nextDouble()
                runningSum += next - rows[k]
                rows[k] = next
            }
            diff = diff ushr 1
            k++
        }
        val z = (runningSum - octaves * HALF) * invSigmaSqrt2
        val u = HALF * (1.0 + erf(z))
        return u.coerceIn(0.0, 1.0 - EPSILON)
    }

    /** Next 1/f sample centered in [-0.5, 0.5). */
    fun centered(): Double = nextDouble() - HALF

    /** Next 1/f integer in [0, bound), visiting every bucket evenly over time. */
    fun nextInt(bound: Int): Int = (nextDouble() * bound).toInt().coerceIn(0, bound - 1)

    /** Abramowitz & Stegun 7.1.26 rational approximation to erf(x), max error 1.5e-7. */
    private fun erf(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        val ax = abs(x)
        val t = 1.0 / (1.0 + ERF_P * ax)
        val poly = ((((ERF_A5 * t + ERF_A4) * t + ERF_A3) * t + ERF_A2) * t + ERF_A1) * t
        return sign * (1.0 - poly * exp(-ax * ax))
    }

    companion object {
        const val DEFAULT_OCTAVES = 8
        private const val HALF = 0.5
        private const val EPSILON = 1e-12
        private const val ERF_P = 0.3275911
        private const val ERF_A1 = 0.254829592
        private const val ERF_A2 = -0.284496736
        private const val ERF_A3 = 1.421413741
        private const val ERF_A4 = -1.453152027
        private const val ERF_A5 = 1.061405429
    }
}
