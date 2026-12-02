package org.meshtastic.aether.visual

import org.meshtastic.aether.mood.RotationTargets
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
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
 * One node's strand: its place in the disc ([DiscPoint]), smoothed bearing and reach, per-node styling, and its
 * pendulum sway with transient packet kicks. Kept in the node's [Orb.visualState] under [StrandsVisual].
 */
internal class Strand(node: Long) : DiscPoint() {
    /** Radians clockwise from north, -PI..PI, as the node stands from our own node. */
    var bearing = 0.0
        private set

    /** 0..1, how far the strand hangs: 1 for the nearest node, near 0 for one with no position on the rim. */
    var reach = 0.0
        private set

    /** Smoothed bearing (-PI..PI) and reach (0..1) eased on MQTT churn so strands glide rather than snap. */
    var shownBearing = 0.0
        private set
    var shownReach = 0.0
        private set

    val style = NodeStyle()

    /** The pendulum's phase in radians and its period in seconds; a longer strand swings more slowly. */
    var phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * 2 * PI
        private set
    private val jitter: Double = 1 + PERIOD_JITTER * (2 * SceneModel.unit(Rng.mix(node + PERIOD_SALT)) - 1)
    var period = SHORTEST_PERIOD
        private set
    private var settled = false

    // Damped harmonic impulse from packets heard: position in radians, velocity in rad/s.
    private var kPos = 0.0
    private var kVel = 0.0
    private var kickSign = if (SceneModel.unit(Rng.mix(node + SIGN_SALT)) >= 0.5) 1.0 else -1.0

    /**
     * Derives the bearing, length and period from the place [DiscLayout] just gave the strand, at [seconds] of
     * the visual's clock. A node joining farther out re-ranks the others and so changes their periods; the phase moves
     * with it so the pendulum carries on from where it was instead of jumping.
     */
    fun settle(seconds: Double) {
        bearing = atan2(x, -y)
        reach = ((1 - hypot(x, y)) / NEAREST_SPAN).coerceIn(0.0, 1.0)
        // A pendulum's period goes with the square root of its length.
        val next = SHORTEST_PERIOD * sqrt(1 + (LONGEST_RATIO - 1) * reach) * jitter
        if (settled) {
            if (next != period) phase = (phase + 2 * PI * seconds * (1 / period - 1 / next)).mod(2 * PI)
        } else {
            shownBearing = bearing
            shownReach = reach
        }
        period = next
        settled = true
    }

    /** Gives the strand a gentle velocity kick on packet arrival, producing a smooth damped swing without jumping. */
    fun kick(strength: Float) {
        val impulse = strength.toDouble().coerceIn(0.0, 1.0) * KICK_IMPULSE * kickSign
        kickSign = -kickSign
        val omega = 2 * PI / period
        kVel = (kVel + impulse * omega).coerceIn(-MAX_KICK * omega, MAX_KICK * omega)
    }

    /** Glides bearing/reach, steps per-node styling and integrates the damped harmonic kick over [dtSeconds]. */
    fun step(o: Orb, dtSeconds: Double, glide: Double) {
        ease(glide)
        if (glide > 0.0) {
            var delta = (bearing - shownBearing).mod(2 * PI)
            if (delta > PI) delta -= 2 * PI
            shownBearing += delta * glide
            if (shownBearing > PI) shownBearing -= 2 * PI
            if (shownBearing < -PI) shownBearing += 2 * PI
            shownReach += (reach - shownReach) * glide
        }
        style.step(o, dtSeconds)
        if (dtSeconds > 0.0 && (kPos != 0.0 || kVel != 0.0)) {
            val omega = 2 * PI / period
            val decay = exp(-dtSeconds / KICK_TAU_SECONDS)
            val c = cos(omega * dtSeconds)
            val s = sin(omega * dtSeconds)
            val x0 = kPos
            val v0 = kVel / omega
            kPos = ((x0 * c + v0 * s) * decay).coerceIn(-MAX_KICK, MAX_KICK)
            kVel = (-x0 * s + v0 * c) * omega * decay
            if (abs(kPos) < KICK_EPSILON && abs(kVel) < KICK_EPSILON) {
                kPos = 0.0
                kVel = 0.0
            }
        }
    }

    /** The strand's swing from hanging straight down at [seconds] of the visual's clock, in radians. */
    fun swing(seconds: Double): Double =
        SWING * sin(2 * PI * seconds / period + phase) +
            BREEZE * sin(2 * PI * seconds / BREEZE_PERIOD - bearing)

    /** The strand's live swing paced by the mood's [breezePhase], [gravity] and [wobble], plus any packet kick. */
    fun swing(seconds: Double, breezePhase: Double, gravity: Double, wobble: Double): Double {
        val swingAmp = SWING * (GRAVITY_SWING_BASE - GRAVITY_SWING_SPAN * gravity)
        val wobbleFactor = WOBBLE_BREEZE_BASE + WOBBLE_BREEZE_SPAN * wobble / RotationTargets.NEUTRAL_WOBBLE_DEGREES
        val breezeAmp = (BREEZE * wobbleFactor).coerceAtMost(MAX_BREEZE)
        val total = swingAmp * sin(2 * PI * seconds / period + phase) +
            breezeAmp * sin(breezePhase - shownBearing) + kPos
        return total.coerceIn(-MAX_TOTAL_SWING, MAX_TOTAL_SWING)
    }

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
        private const val SIGN_SALT = 33

        private const val KICK_IMPULSE = 0.012
        private const val KICK_TAU_SECONDS = 4.5
        private const val MAX_KICK = 0.014
        private const val KICK_EPSILON = 1e-5
        private const val GRAVITY_SWING_BASE = 1.15
        private const val GRAVITY_SWING_SPAN = 0.30
        private const val WOBBLE_BREEZE_BASE = 0.65
        private const val WOBBLE_BREEZE_SPAN = 0.35
        private const val MAX_BREEZE = 0.050
        private const val MAX_TOTAL_SWING = 0.104
    }
}

/** One scene's strands: where each hangs, the atmosphere and continuous clocks its sway and arc breath run on. */
internal class StrandsInstance : VisualInstance {
    val atmosphere = VisualAtmosphere()

    /** Seconds of the visual's own breath clock, slowed under reduced motion. */
    val seconds: Double get() = atmosphere.breath.seconds

    /** Continuous phase 0..2 pi of the compass breeze, paced and steered by the mood. */
    var breezePhase = 0.0
        private set

    override fun onTexture(texture: Texture) = atmosphere.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
        (scene.orb(node)?.visualState(StrandsVisual) as? Strand)?.kick(strength)
    }

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, StrandsVisual) { Strand(it.node) }
        for (o in scene.orbs) (o.visualState(StrandsVisual) as? Strand)?.settle(seconds)
    }

    /** Under reduced motion the strands sway at [turnScale] of their pace. */
    override fun step(scene: SceneModel, dtSeconds: Double) {
        atmosphere.step(scene, dtSeconds)
        if (dtSeconds > 0.0) {
            breezePhase = (
                breezePhase +
                    2 * PI * dtSeconds * scene.turnScale * atmosphere.direction /
                    (Strand.BREEZE_PERIOD * atmosphere.drift.scale)
                ).mod(2 * PI)
        }
        val glide = DiscLayout.glideFactor(dtSeconds)
        for (o in scene.orbs) (o.visualState(StrandsVisual) as? Strand)?.step(o, dtSeconds, glide)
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
