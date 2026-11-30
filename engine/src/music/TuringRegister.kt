package org.meshtastic.aether.music

/**
 * 16-bit probability-mutating shift register (after Tom Whitwell's Music Thing Modular Turing Machine and Minsky &
 * Fredkin's Triadex Muse). At mutation 0 the register locks into an exact repeating loop of [length] steps; as
 * mutation rises, the recirculating bit occasionally flips so patterns drift organically between order and surprise.
 */
class TuringRegister(seed: Long, private val length: Int = DEFAULT_LENGTH) {
    private val mask: Int = (1 shl length.coerceIn(MIN_LENGTH, MAX_LENGTH)) - 1
    private val topShift: Int = length.coerceIn(MIN_LENGTH, MAX_LENGTH) - 1
    private var bits: Int = (Rng.mix(seed).toInt() and mask).let { if (it == 0) 1 else it }

    /** Current lowest bit as a rhythmic gate. */
    val gate: Boolean get() = (bits and 1) != 0

    /** Current 8-bit normalized value in [0, 1] from the low byte of the register. */
    val level: Float get() = (bits and BYTE_MASK) / BYTE_MAX

    /** Advances the register by one step, flipping the recirculated bit with probability [mutation] in [0, 1]. */
    fun step(rng: Rng, mutation: Double): Boolean {
        val out = bits and 1
        val flip = mutation > 0.0 && rng.nextDouble() < mutation.coerceIn(0.0, 1.0)
        val feed = if (flip) out xor 1 else out
        bits = ((bits ushr 1) or (feed shl topShift)) and mask
        return gate
    }

    /** Injects a mesh event into the register by XORing a single deterministic bit from [node]. */
    fun perturb(node: Long) {
        val pos = (Rng.mix(node) ushr NODE_BIT_SHIFT).mod(length.toLong()).toInt()
        bits = (bits xor (1 shl pos)) and mask
        if (bits == 0) bits = 1
    }

    companion object {
        const val MIN_LENGTH = 4
        const val DEFAULT_LENGTH = 16
        const val MAX_LENGTH = 16
        private const val NODE_BIT_SHIFT = 33
        private const val BYTE_MASK = 0xFF
        private const val BYTE_MAX = 255f
    }
}
