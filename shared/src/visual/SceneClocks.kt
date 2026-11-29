package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.ParamValues
import kotlin.math.PI
import kotlin.math.exp

/**
 * A clock that advances by `dt / scale`: changing [scale] changes the rate and never moves the value, so no phase read
 * from it jumps.
 */
internal class PhaseClock {
    var scale = 1.0
        set(value) {
            field = clamp(value)
        }
    var seconds = 0.0
        private set

    fun advance(dtSeconds: Double) {
        seconds += dtSeconds / scale
    }

    companion object {
        const val MIN_SCALE = 0.25
        const val MAX_SCALE = 4.0

        /** [value] inside [MIN_SCALE]..[MAX_SCALE], or neutral 1.0 when it is not a finite number. */
        fun clamp(value: Double): Double = if (value.isFinite()) value.coerceIn(MIN_SCALE, MAX_SCALE) else 1.0
    }
}

/**
 * The scene's slow clocks: the cloud breath, the orb drift, the orb breath and the anchor ring. Each period scale eases
 * toward the mood's, so a new reading bends a motion's pace and never jumps its phase. The flat scene and every spatial
 * view read these same clocks.
 */
internal class SceneClocks {
    val cloud = PhaseClock()
    val drift = PhaseClock()
    val orbBreath = PhaseClock()

    /** The anchor ring's period scale; it multiplies both the linked and the unlinked period. */
    var anchorScale = 1.0
        private set

    /** The anchor ring's phase, 0..2 pi. */
    var anchorPhase = 0.0
        private set

    /** Eases each scale toward [params] over [dtSeconds], then advances every clock; [linked] picks the ring period. */
    fun step(dtSeconds: Double, params: ParamValues, linked: Boolean) {
        val ease = 1 - exp(-dtSeconds / PERIOD_EASE_SECONDS)
        cloud.scale += (params.breathPeriodScale - cloud.scale) * ease
        orbBreath.scale += (params.breathPeriodScale - orbBreath.scale) * ease
        drift.scale += (params.driftPeriodScale - drift.scale) * ease
        anchorScale = PhaseClock.clamp(anchorScale + (params.anchorPeriodScale - anchorScale) * ease)
        val period = if (linked) ANCHOR_PERIOD_SECONDS else UNLINKED_ANCHOR_PERIOD_SECONDS
        anchorPhase = (anchorPhase + 2 * PI * dtSeconds / (period * anchorScale)).mod(2 * PI)
        cloud.advance(dtSeconds)
        drift.advance(dtSeconds)
        orbBreath.advance(dtSeconds)
    }

    private companion object {
        /** Time constant of a period scale easing toward the mood's. */
        const val PERIOD_EASE_SECONDS = 10.0
        const val ANCHOR_PERIOD_SECONDS = 8.0
        const val UNLINKED_ANCHOR_PERIOD_SECONDS = 16.0
    }
}
