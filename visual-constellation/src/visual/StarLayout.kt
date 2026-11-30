package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One node's star: where it stands in the unit disc ([x] east, [y] south, the rim at 1), its color and its twinkle.
 * Kept in the node's [Orb.visualState] under [ConstellationVisual].
 */
internal class Star(node: Long) {
    var x = 0.0
    var y = 0.0

    /** Kilometres east and north of the origin, for a node that reported a position. */
    var east = 0.0
    var north = 0.0
    val km: Double get() = hypot(east, north)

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

/**
 * Lays the stars out: a node that reported a position stands at its true bearing from the origin (our node, else the
 * middle of the nodes that have a place), and its distance from the centre follows its rank from nearest to farthest,
 * spread so the stars fill the disc evenly however the mesh's distances bunch. A nearer node is always nearer the
 * centre; the sky keeps the order of distances, not their scale. A node with no position stands on the rim at a
 * bearing fixed by its node number.
 */
internal object StarLayout {
    private const val KM_PER_DEGREE = 111.32
    private const val DEGREES_TO_RADIANS = PI / 180
    private const val INNER = 0.12
    private const val PLACED_REACH = 0.88
    private const val RIM = 0.94
    private const val RIM_SPREAD = 0.05
    private const val BEARING_SALT = 21
    private const val RIM_SALT = 22

    fun place(scene: SceneModel, visual: SceneVisual) {
        val origin = scene.origin ?: centroid(scene.orbs)
        val placed = ArrayList<Orb>()
        for (o in scene.orbs) {
            val star = o.visualState(visual) as? Star ?: Star(o.node).also { o.setVisualState(visual, it) }
            val p = o.position
            if (origin != null && p != null) {
                star.east = eastKm(origin, p)
                star.north = northKm(origin, p)
                placed += o
            } else {
                val bearing = SceneModel.unit(Rng.mix(o.node + BEARING_SALT)) * 2 * PI
                val r = RIM + RIM_SPREAD * SceneModel.unit(Rng.mix(o.node + RIM_SALT))
                star.x = r * sin(bearing)
                star.y = -r * cos(bearing)
            }
        }
        placed.sortBy { (it.visualState(visual) as Star).km }
        val last = (placed.size - 1).coerceAtLeast(1)
        for ((rank, o) in placed.withIndex()) {
            val star = o.visualState(visual) as Star
            val d = star.km
            val r = INNER + (PLACED_REACH - INNER) * sqrt(rank.toDouble() / last)
            star.x = if (d > 0) star.east / d * r else 0.0
            star.y = if (d > 0) -star.north / d * r else -r
        }
    }

    private fun eastKm(from: GeoPoint, to: GeoPoint): Double =
        (to.lon - from.lon) * KM_PER_DEGREE * cos(from.lat * DEGREES_TO_RADIANS)

    private fun northKm(from: GeoPoint, to: GeoPoint): Double = (to.lat - from.lat) * KM_PER_DEGREE

    private fun centroid(orbs: Collection<Orb>): GeoPoint? {
        var lat = 0.0
        var lon = 0.0
        var n = 0
        for (o in orbs) {
            val p = o.position ?: continue
            lat += p.lat
            lon += p.lon
            n++
        }
        return if (n == 0) null else GeoPoint(lat / n, lon / n)
    }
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
