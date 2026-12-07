package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.music.Rng
import kotlin.math.PI
import kotlin.math.TAU
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A node's place in the unit disc ([x] east, [y] south, the rim at 1), as [DiscLayout] lays it out. A visual keeps
 * its own subclass in the node's [Orb.visualState]. [shownX] and [shownY] glide smoothly toward [x] and [y] when
 * nodes join or leave instead of snapping on a re-rank.
 */
open class DiscPoint {
    var x = 0.0
    var y = 0.0

    /** Drawn disc coordinates, eased smoothly toward [x], [y] over [DiscLayout.GLIDE_SECONDS]. */
    var shownX = 0.0
        private set
    var shownY = 0.0
        private set

    /** Kilometres east and north of the layout's origin, for a node that reported a position. */
    var east = 0.0
    var north = 0.0

    /** Whether the node reported a position, so it stands at its bearing rather than on the rim. */
    var placed = false

    /** Distance in kilometres from the origin when [placed], cached once per layout. */
    var km = 0.0

    private var hasShown = false

    internal fun initShown() {
        if (hasShown) return
        shownX = x
        shownY = y
        hasShown = true
    }

    /** Eases [shownX] and [shownY] toward the laid-out [x] and [y] by [glide] 0..1. */
    fun ease(glide: Double) {
        if (glide <= 0.0) return
        shownX += (x - shownX) * glide
        shownY += (y - shownY) * glide
    }
}

/**
 * Lays nodes out in the unit disc as a map seen from above: a node that reported a position stands at its true bearing
 * from the origin (our node, else the middle of the nodes that have a place), and its distance from the centre follows
 * its rank from nearest to farthest, spread so the nodes fill the disc evenly however the mesh's distances bunch. A
 * nearer node is always nearer the centre; the disc keeps the order of distances, not their scale. A node with no
 * position stands on the rim at a bearing fixed by its node number, or inside the disc when a visual asks to scatter
 * them.
 */
object DiscLayout {
    private const val KM_PER_DEGREE = 111.32
    private const val DEGREES_TO_RADIANS = PI / 180
    private const val INNER = 0.12
    private const val PLACED_REACH = 0.88
    private const val RIM = 0.94
    private const val RIM_SPREAD = 0.05
    private const val BEARING_SALT = 21
    private const val RIM_SALT = 22
    private const val SCATTER_SALT = 23
    private const val SCATTER_REACH = 0.76

    /** Time constant of a point gliding to a new laid-out place when another node joins or leaves. */
    const val GLIDE_SECONDS = 2.5

    /** Exponential smoothing factor for gliding over [dtSeconds]. */
    fun glideFactor(dtSeconds: Double): Double =
        if (dtSeconds <= 0.0) 0.0 else 1.0 - exp(-dtSeconds / GLIDE_SECONDS)

    /**
     * Places every node of [scene], making its [P] under [visual] with [make] the first time. A node with no position
     * stands on the rim; with [scatterUnplaced] it lands at a radius from [INNER] to the placed nodes' reach, fixed by
     * its node number and spread evenly over the disc's area, never on the rim.
     */
    fun <P : DiscPoint> place(
        scene: SceneModel,
        visual: SceneVisual,
        scatterUnplaced: Boolean = false,
        make: (Orb) -> P,
    ) {
        val origin = scene.origin ?: centroid(scene.orbs)
        val placed = ArrayList<DiscPoint>()
        for (o in scene.orbs) {
            @Suppress("UNCHECKED_CAST")
            val point = o.visualState(visual) as? P ?: make(o).also { o.setVisualState(visual, it) }
            val p = o.position
            point.placed = origin != null && p != null
            if (origin != null && p != null) {
                point.east = eastKm(origin, p)
                point.north = northKm(origin, p)
                point.km = hypot(point.east, point.north)
                placed += point
            } else {
                point.km = 0.0
                val bearing = SceneModel.unit(Rng.mix(o.node + BEARING_SALT)) * TAU
                val r = if (scatterUnplaced) {
                    INNER + SCATTER_REACH * sqrt(SceneModel.unit(Rng.mix(o.node + SCATTER_SALT)))
                } else {
                    RIM + RIM_SPREAD * SceneModel.unit(Rng.mix(o.node + RIM_SALT))
                }
                point.x = r * sin(bearing)
                point.y = -r * cos(bearing)
                point.initShown()
            }
        }
        placed.sortBy { it.km }
        val last = (placed.size - 1).coerceAtLeast(1)
        for ((rank, point) in placed.withIndex()) {
            val d = point.km
            val r = INNER + (PLACED_REACH - INNER) * sqrt(rank.toDouble() / last)
            point.x = if (d > 0) point.east / d * r else 0.0
            point.y = if (d > 0) -point.north / d * r else -r
            point.initShown()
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
