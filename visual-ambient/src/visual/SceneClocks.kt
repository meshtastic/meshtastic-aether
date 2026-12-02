package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.ParamValues
import kotlin.math.PI
import kotlin.math.exp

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
