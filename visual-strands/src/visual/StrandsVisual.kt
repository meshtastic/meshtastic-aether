package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The mesh as strands hung across the compass: one thread for each node, hung at the node's bearing from our own node,
 * longer the nearer the node is, with a bead of light at its end that brightens when the node is heard. Every strand
 * sways slowly on its own pendulum, with a soft breeze passing round the compass, so nothing on the screen stands
 * still. One line and one sprite a node, plus a ring when heard.
 */
object StrandsVisual : SceneVisual {
    override val id = "strands"
    override val name = "Strands"

    /** How it looks, never what moves it. */
    override val description = "Swaying strands hung around the compass, each ending in a bead of light."

    override fun create(): VisualInstance = StrandsInstance()
}

/**
 * One node's strand: its place in the disc ([DiscPoint]), from which its bearing and length follow, and its own sway.
 * Kept in the node's [Orb.visualState] under [StrandsVisual].
 */
internal class Strand(node: Long) : DiscPoint() {
    /** Radians clockwise from north, -PI..PI, as the node stands from our own node. */
    var bearing = 0.0
        private set

    /** 0..1, how far the strand hangs: 1 for the nearest node, near 0 for one with no position on the rim. */
    var reach = 0.0
        private set

    /** The strand's color, from Meshtastic green when near to a pale blue when far. */
    var tint = FAR
        private set

    /** The pendulum's phase in radians and its period in seconds; a longer strand swings more slowly. */
    var phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * 2 * PI
        private set
    private val jitter: Double = 1 + PERIOD_JITTER * (2 * SceneModel.unit(Rng.mix(node + PERIOD_SALT)) - 1)
    var period = SHORTEST_PERIOD
        private set
    private var settled = false

    /**
     * Derives the bearing, length, color and period from the place [DiscLayout] just gave the strand, at [seconds] of
     * the visual's clock. A node joining farther out re-ranks the others and so changes their periods; the phase moves
     * with it so the pendulum carries on from where it was instead of jumping.
     */
    fun settle(seconds: Double) {
        bearing = atan2(x, -y)
        reach = ((1 - hypot(x, y)) / NEAREST_SPAN).coerceIn(0.0, 1.0)
        tint = DisplayList.mix(FAR, NEAR, reach.toFloat())
        // A pendulum's period goes with the square root of its length.
        val next = SHORTEST_PERIOD * sqrt(1 + (LONGEST_RATIO - 1) * reach) * jitter
        if (settled && next != period) phase = (phase + 2 * PI * seconds * (1 / period - 1 / next)).mod(2 * PI)
        period = next
        settled = true
    }

    /** The strand's swing from hanging straight down at [seconds] of the visual's clock, in radians. */
    fun swing(seconds: Double): Double =
        SWING * sin(2 * PI * seconds / period + phase) +
            BREEZE * sin(2 * PI * seconds / BREEZE_PERIOD - bearing)

    companion object {
        /** A strand swings up to this far either side of straight down, about 3 degrees... */
        const val SWING = 0.055

        /** ...and a breeze adds up to this much, passing once round the compass every [BREEZE_PERIOD]. */
        const val BREEZE = 0.035
        const val BREEZE_PERIOD = 47.0

        /** The shortest strand swings once in this many seconds; the longest hangs [LONGEST_RATIO] times as long. */
        const val SHORTEST_PERIOD = 9.0
        const val LONGEST_RATIO = 3.0
        private const val PERIOD_JITTER = 0.12

        /** [DiscLayout] puts the nearest node this far from the centre at least, so reach 1 starts there. */
        private const val NEAREST_SPAN = 0.88
        private const val PHASE_SALT = 31
        private const val PERIOD_SALT = 32
        val NEAR = 0xFF67EA94.toInt()
        val FAR = 0xFFB0BFF0.toInt()
    }
}

/** One scene's strands: where each hangs, and the visual's own clock the sway and the arc's breath run on. */
internal class StrandsInstance : VisualInstance {
    /** Seconds of the visual's own clock, slowed under reduced motion. */
    var seconds = 0.0
        private set

    override fun onTexture(texture: Texture) = Unit

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, StrandsVisual) { Strand(it.node) }
        for (o in scene.orbs) (o.visualState(StrandsVisual) as? Strand)?.settle(seconds)
    }

    /** Under reduced motion the strands sway at [turnScale] of their pace. */
    override fun step(scene: SceneModel, dtSeconds: Double) {
        seconds += dtSeconds * scene.turnScale
    }

    override fun flatView(): FlatView {
        val loom = FlatLoom()
        val emitter = StrandsEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            loom.begin(width, height, dp)
            emitter.emit(scene, light, loom, out)
        }
    }

    override fun spatialView(): SpatialView {
        val loom = RingLoom()
        val emitter = StrandsEmitter(this)
        return SpatialView { scene, light, _, out -> emitter.emit(scene, light, loom, out) }
    }
}
