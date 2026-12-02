package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.PI

/**
 * One node's star: where it stands in the unit disc ([DiscPoint]) and its twinkle. Kept in the node's
 * [Orb.visualState] under [ConstellationVisual].
 */
internal class Star(node: Long) : DiscPoint() {
    /** The twinkle's phase and rate in radians and radians a second. */
    val phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * 2 * PI
    val rate: Double = TWINKLE_MIN_RATE + TWINKLE_RATE_SPREAD * SceneModel.unit(Rng.mix(node + RATE_SALT))

    private companion object {
        const val PHASE_SALT = 12
        const val RATE_SALT = 13
        const val TWINKLE_MIN_RATE = 0.6
        const val TWINKLE_RATE_SPREAD = 1.4
    }
}

/** Lays the stars out as [DiscLayout] lays out any map of the mesh seen from above. */
internal object StarLayout {
    fun place(scene: SceneModel, visual: SceneVisual) = DiscLayout.place(scene, visual) { Star(it.node) }
}
