package org.meshtastic.aether.visual

import kotlin.math.exp

// The scene's facts at its current frame: pure reads of its state for a visual, changing nothing.

private const val IDLE_FADE_SECONDS = 3600.0
private const val FLASH_TAU_SECONDS = 12.0
private const val NOTE_PULSE = 0.45
private const val NOTE_PULSE_TAU_SECONDS = 2.5

/**
 * Glow 0..1 of [orb] now: an idle core that eases from [SceneModel.IDLE_CORE] toward [SceneModel.IDLE_FLOOR] and never
 * below it, plus a flash at a packet decaying over seconds and a smaller pulse for each of its notes.
 */
fun SceneModel.glow(orb: Orb): Double {
    val reference = if (orb.lastActiveFrame == Orb.NEVER) orb.seenFrame else orb.lastActiveFrame
    val since = (lastFrame - reference).coerceAtLeast(0L).toDouble() / sampleRate
    val idle = SceneModel.IDLE_FLOOR + (SceneModel.IDLE_CORE - SceneModel.IDLE_FLOOR) * exp(-since / IDLE_FADE_SECONDS)
    var g = idle
    if (orb.lastActiveFrame != Orb.NEVER) g += (1.0 - idle) * exp(-since / FLASH_TAU_SECONDS)
    if (orb.notePulseFrame != Orb.NEVER) {
        val noteSince = (lastFrame - orb.notePulseFrame).coerceAtLeast(0L).toDouble() / sampleRate
        g += NOTE_PULSE * orb.notePulseStrength * exp(-noteSince / NOTE_PULSE_TAU_SECONDS)
    }
    return g.coerceAtMost(1.0)
}

/** 0..1 progress of [r] through its life. */
fun SceneModel.progress(r: Ripple): Double =
    ((lastFrame - r.startFrame).toDouble() / sampleRate / SceneModel.RIPPLE_LIFE_SECONDS).coerceIn(0.0, 1.0)

/**
 * How far out [r]'s ring has spread, 0..1 of its full reach: its [progress], or a fixed [ReducedMotion.RIPPLE_SPREAD]
 * under [SceneModel.reducedMotion], so the ring fades in place instead of growing.
 */
fun SceneModel.spread(r: Ripple): Double = if (reducedMotion) ReducedMotion.RIPPLE_SPREAD else progress(r)

/** The share of its speed the cloud turns at: 1.0, or [ReducedMotion.TURN_SCALE] under [SceneModel.reducedMotion]. */
val SceneModel.turnScale: Double get() = if (reducedMotion) ReducedMotion.TURN_SCALE else 1.0

/** 0..1 progress of [p] along its leg; 1.0 is arrival. */
fun SceneModel.progress(p: Pulse): Double =
    ((lastFrame - p.startFrame).toDouble() / (p.endFrame - p.startFrame).coerceAtLeast(1L)).coerceIn(0.0, 1.0)

/** The edge's weight when heard now, fading linearly to 0 over [SceneModel.EDGE_FADE_SECONDS]. */
fun SceneModel.edgeStrength(edge: Edge): Double = edgeSet.glow(edge, lastFrame)
