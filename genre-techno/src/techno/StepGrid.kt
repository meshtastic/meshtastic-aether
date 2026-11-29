package org.meshtastic.aether.techno

import kotlin.math.ceil

/**
 * The 16th-note grid the sequencer plays: step 0 at [anchor] (the first step of a bar), steps [stepFrames] apart, and
 * odd steps swung late by [swing] of a step. [previous] is the grid in force before [anchor], for frames a tempo change
 * has not reached yet. Immutable, so the composer can publish it to the main thread for the ripple estimate.
 */
internal class StepGrid(
    val anchor: Double,
    val stepFrames: Double,
    val swing: Double,
    val previous: StepGrid? = null,
) {
    /** The unswung frame of step [k], as a fraction. */
    fun straightAt(k: Long): Double = anchor + k * stepFrames

    /** The frame step [k] sounds at, swing included. */
    fun frameOf(k: Long): Long = (straightAt(k) + if (k % 2L != 0L) stepFrames * swing else 0.0).toLong()

    /** The first step frame at or after [frame]. */
    fun firstAtOrAfter(frame: Long): Long {
        val prev = previous
        if (prev != null && frame < anchor) {
            val p = prev.firstAtOrAfter(frame)
            return if (p < anchor) p else frameOf(0L)
        }
        var k = ceil((frame - anchor) / stepFrames).toLong().coerceAtLeast(0L)
        // The step before may be an odd one swung late enough to still be ahead.
        if (k > 0L && frameOf(k - 1L) >= frame) k--
        return frameOf(k)
    }

    /** A grid at [stepFrames] from [anchor] on, with this one (without its own history) before it. */
    fun retimed(anchor: Double, stepFrames: Double): StepGrid =
        StepGrid(anchor, stepFrames, swing, StepGrid(this.anchor, this.stepFrames, swing))
}
