package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.PI

/**
 * One node's star: where it stands in the unit disc ([DiscPoint]), its color and its twinkle. Kept in the node's
 * [Orb.visualState] under [ConstellationVisual].
 */
internal class Star(node: Long) : DiscPoint() {
    /** The star's color, from blue-white through white to a warm amber, fixed by the node number. */
    val tint: Int = starTint(SceneModel.unit(Rng.mix(node + TINT_SALT)))

    /** The twinkle's phase and rate in radians and radians a second. */
    val phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * 2 * PI
    val rate: Double = TWINKLE_MIN_RATE + TWINKLE_RATE_SPREAD * SceneModel.unit(Rng.mix(node + RATE_SALT))

    private companion object {
        const val TINT_SALT = 11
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

private const val BLUE_WHITE = 0xFFCADBFF.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val AMBER = 0xFFFFD9A8.toInt()

/** A star's color at [t] 0..1: blue-white, white at the middle, warm amber. */
internal fun starTint(t: Double): Int = if (t < HALF) {
    DisplayList.mix(BLUE_WHITE, WHITE, (t / HALF).toFloat())
} else {
    DisplayList.mix(WHITE, AMBER, ((t - HALF) / HALF).toFloat())
}

private const val HALF = 0.5
