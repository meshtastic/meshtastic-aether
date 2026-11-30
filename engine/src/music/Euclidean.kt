package org.meshtastic.aether.music

/**
 * Maximally even Euclidean rhythms E(pulses, steps, rotation) via Bresenham's formulation (Toussaint 2005).
 */
object Euclidean {
    /** True when [step] carries a hit in the [steps]-step necklace with [pulses] hits rotated by [rotation]. */
    fun hit(step: Long, pulses: Int, steps: Int, rotation: Int = 0): Boolean {
        if (steps <= 0 || pulses <= 0) return false
        val pos = (step + rotation).mod(steps.toLong()).toInt()
        return pulses >= steps || (pos * pulses) % steps < pulses
    }
}
