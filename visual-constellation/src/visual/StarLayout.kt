package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.exp

/**
 * One node's star: where it stands in the unit disc ([DiscPoint]), its twinkle, per-node look and transient packet
 * flare. Kept in the node's [Orb.visualState] under [ConstellationVisual].
 */
internal class Star(node: Long) : DiscPoint() {
    /** The twinkle's phase and rate in radians and radians a second. */
    val phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * 2 * PI
    val rate: Double = TWINKLE_MIN_RATE + TWINKLE_RATE_SPREAD * SceneModel.unit(Rng.mix(node + RATE_SALT))

    val style = NodeStyle()

    /** Transient brightness bloom 0..1 triggered on a packet heard, decaying exponentially. */
    var flare = 0.0
        private set

    fun flare(strength: Float) {
        val add = strength.toDouble().coerceIn(0.0, 1.0) * FLARE_GAIN
        flare = (flare + add).coerceAtMost(1.0)
    }

    fun step(o: Orb, dtSeconds: Double, glide: Double) {
        ease(glide)
        style.step(o, dtSeconds)
        if (flare > 0.0 && dtSeconds > 0.0) {
            flare *= exp(-dtSeconds / FLARE_TAU_SECONDS)
            if (flare < FLARE_EPSILON) flare = 0.0
        }
    }

    private companion object {
        const val PHASE_SALT = 12
        const val RATE_SALT = 13
        const val TWINKLE_MIN_RATE = 0.6
        const val TWINKLE_RATE_SPREAD = 1.4
        const val FLARE_GAIN = 0.85
        const val FLARE_TAU_SECONDS = 2.8
        const val FLARE_EPSILON = 1e-4
    }
}

/** Lays the stars out as [DiscLayout] lays out any map of the mesh seen from above. */
internal object StarLayout {
    fun place(scene: SceneModel, visual: SceneVisual) = DiscLayout.place(scene, visual) { Star(it.node) }
}
