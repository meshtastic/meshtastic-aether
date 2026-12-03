package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The mesh as a glowing holiday tree: each node is a colorful ornament hung on layered evergreen boughs according to
 * its bearing and distance, crowned by our own node as a breathing eight-pointed star topper while gentle snow drifts
 * across the winter sky.
 */
object HolidayVisual : SceneVisual {
    override val id = "holiday"
    override val name = "Holiday"
    override val description = "Glowing ornaments on an evergreen, with snow that settles on its boughs."

    override fun create(): VisualInstance = HolidayInstance()
}

/**
 * One node's ornament on the tree: its disc place ([DiscPoint]), smoothed height [shownTier] (0 crown .. 1 base) and
 * [shownBearing] (-PI..PI), per-node styling, slow twinkle phase and transient packet flare.
 */
internal class Ornament(node: Long) : DiscPoint() {
    /** 0 near the leader tip .. 1 at the lowest boughs; whorl k holds a share proportional to k + 1. */
    var tier = DEFAULT_TIER
        private set

    /** Radians clockwise from north, -PI..PI. */
    var bearing = 0.0
        private set

    var shownTier = DEFAULT_TIER
        private set
    var shownBearing = 0.0
        private set

    /** Share of its bough's length the ornament hangs at: 1 at the tip, inward for a crowded or unplaced node. */
    var along = 1f
        private set

    private val slotHash = SceneModel.unit(Rng.mix(node + JITTER_SALT))

    /** Slow sinusoidal twinkle phase and period in seconds. */
    val twinklePhase: Double = SceneModel.unit(Rng.mix(node + TWINKLE_PHASE_SALT)) * TWO_PI
    val twinklePeriod: Double = MIN_TWINKLE_SEC +
        (MAX_TWINKLE_SEC - MIN_TWINKLE_SEC) * SceneModel.unit(Rng.mix(node + TWINKLE_PERIOD_SALT))

    val style = NodeStyle()

    /** Transient brightness boost 0..1 when a packet is heard from this node. */
    var flare = 0.0
        private set

    private var settled = false

    /** Fixed by its node number: the draw that ranks a node with no position, uniform so these spread over the tree. */
    private val unplacedRank: Double = SceneModel.unit(Rng.mix(node + UNPLACED_SALT))

    /** Takes the node's tier from its layout rank and its place on a bough from how crowded the tree is. */
    fun settle(count: Int) {
        bearing = atan2(x, -y)
        val rank = if (placed) {
            val norm = ((hypot(x, y) - DISC_INNER) / DISC_SPAN).coerceIn(0.0, 1.0)
            norm * norm
        } else {
            unplacedRank
        }
        tier = BoughTable.tierOfRank(rank)
        val spare = (count / BoughTable.COUNT).coerceIn(0, MAX_INWARD)
        val slot = if (placed) {
            (slotHash * (spare + 1)).toInt().coerceAtMost(spare)
        } else {
            1 + (slotHash * MAX_INWARD).toInt()
        }
        along = 1f - INWARD_STEP * slot.coerceAtMost(MAX_INWARD)
        if (!settled) {
            shownTier = tier
            shownBearing = bearing
            settled = true
        }
    }

    fun spark(strength: Float) {
        val boost = strength.toDouble().coerceIn(0.0, 1.0)
        flare = maxOf(flare, boost)
    }

    fun step(orb: Orb, dtSeconds: Double, glide: Double) {
        ease(glide)
        if (glide > 0.0) {
            shownTier += (tier - shownTier) * glide
            val diff = atan2(sin(bearing - shownBearing), cos(bearing - shownBearing))
            shownBearing = atan2(sin(shownBearing + diff * glide), cos(shownBearing + diff * glide))
        }
        if (dtSeconds > 0.0 && flare > 0.0) {
            flare *= exp(-dtSeconds / FLARE_DECAY_SECONDS)
            if (flare < FLARE_FLOOR) flare = 0.0
        }
        style.step(orb, dtSeconds)
    }

    /** Gentle twinkle factor around 1.0 at [seconds]. */
    fun twinkle(seconds: Double): Float {
        val wave = sin(TWO_PI * seconds / twinklePeriod + twinklePhase)
        return (TWINKLE_BASE + TWINKLE_DEPTH * wave).toFloat()
    }

    private companion object {
        const val TWO_PI = 2.0 * PI
        const val DISC_INNER = 0.12

        // DiscLayout places nodes with a position from 0.12 to 0.88 of the radius, nearest first.
        const val DISC_SPAN = 0.76
        const val MAX_INWARD = 5
        const val INWARD_STEP = 0.15f
        const val DEFAULT_TIER = 0.5
        const val JITTER_SALT = 41
        const val UNPLACED_SALT = 44
        const val TWINKLE_PHASE_SALT = 42
        const val TWINKLE_PERIOD_SALT = 43
        const val MIN_TWINKLE_SEC = 4.5
        const val MAX_TWINKLE_SEC = 10.5
        const val FLARE_DECAY_SECONDS = 2.2
        const val FLARE_FLOOR = 1e-4
        const val TWINKLE_BASE = 0.88
        const val TWINKLE_DEPTH = 0.12
    }
}

/** One scene's winter tree: atmosphere, snowfall clock, slow 3D turn and per-node ornament state. */
internal class HolidayInstance : VisualInstance {
    val atmosphere = VisualAtmosphere()

    /** Continuous twinkle and breath clock in seconds. */
    val seconds: Double get() = atmosphere.breath.seconds

    /** Snowfall clock in seconds, slowed when reduced motion is on. */
    var snowSeconds = 0.0
        private set

    /** Snow settled on the boughs and the ground. */
    val snow = TreeSnow()

    /** Unwrapped sway clock in seconds, so the flat tree's shimmer never jumps; stops with the turn scale. */
    var swayClock = 0.0
        private set

    /** Gentle 3D rotation angle in radians for the spatial tree. */
    var spinAngle = 0.0
        private set

    override val turningDirection: Int?
        get() = when {
            abs(atmosphere.direction) < DIR_DEADBAND -> null
            atmosphere.direction > 0.0 -> 1
            else -> -1
        }

    override fun onTexture(texture: Texture) = atmosphere.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
        val ornament = scene.orb(node)?.visualState(HolidayVisual) as? Ornament ?: return
        ornament.spark(strength)
        val k = BoughTable.whorlOf(ornament.shownTier)
        snow.shed(BoughTable.nearest(k, ornament.shownBearing), ornament.along)
    }

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, HolidayVisual) { Ornament(it.node) }
        val count = scene.orbs.size
        for (o in scene.orbs) {
            (o.visualState(HolidayVisual) as? Ornament)?.settle(count)
        }
    }

    override fun step(scene: SceneModel, dtSeconds: Double) {
        atmosphere.step(scene, dtSeconds)
        if (dtSeconds > 0.0) {
            val scaledDt = dtSeconds * scene.turnScale
            snowSeconds += scaledDt
            swayClock += scaledDt
            snow.step(scaledDt)
            spinAngle = (spinAngle + scaledDt * SPIN_RAD_PER_SEC * atmosphere.direction).mod(TWO_PI)
        }
        val glide = DiscLayout.glideFactor(dtSeconds)
        for (o in scene.orbs) {
            (o.visualState(HolidayVisual) as? Ornament)?.step(o, dtSeconds, glide)
        }
    }

    override fun flatView(): FlatView {
        val space = FlatTree()
        val emitter = HolidayEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            space.begin(width, height, dp)
            emitter.emit(scene, light, space, out)
        }
    }

    override fun spatialView(): SpatialView {
        val space = SpatialTree()
        val emitter = HolidayEmitter(this)
        return SpatialView { scene, light, _, out -> emitter.emit(scene, light, space, out) }
    }

    private companion object {
        const val TWO_PI = 2.0 * PI
        const val SPIN_RAD_PER_SEC = 0.045
        const val DIR_DEADBAND = 0.1
    }
}
