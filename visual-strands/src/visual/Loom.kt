package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a view hangs the strands: across a flat frame's pixels ([FlatLoom]) or on a ring of metres around a viewer
 * ([RingLoom]).
 */
internal interface Loom {
    /** One scene radius, for sizes. */
    val unit: Float

    /** One dp of stroke. */
    val dp: Float

    /** No bead is drawn smaller than this. */
    val minBead: Float

    /**
     * Places [strand]'s top into [top] and its bead into [bead], swung [swing] radians from straight down, with the
     * arc it hangs from lifted [lift] -1..1 of its breath.
     */
    fun hang(strand: Strand, swing: Double, lift: Double, top: Placed, bead: Placed)

    /** Places our own node, the anchor, into [out]. */
    fun anchor(out: Placed)

    /** Adds encrypted-traffic haze in this view's space when visible. */
    @Suppress("LongParameterList")
    fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    )
}

/**
 * The flat view looks out round the whole compass at once: bearing runs across the width on a defined arc, north in
 * the middle, east to the right, west to the left and south at both edges. The strands hang from a shallow arc that
 * dips toward the edges, the nearest longest, and our own node stands at the foot of the frame.
 */
internal class FlatLoom : Loom {
    private var cx = 0f
    private var span = 0f
    private var height = 0f

    override var unit = 0f
        private set
    override var dp = 1f
        private set
    override var minBead = 0f
        private set

    fun begin(width: Float, height: Float, dp: Float) {
        cx = width / 2
        span = width / 2 * FILL
        this.height = height
        unit = minOf(span, height / 2)
        this.dp = dp
        minBead = MIN_BEAD_DP * dp
    }

    override fun hang(strand: Strand, swing: Double, lift: Double, top: Placed, bead: Placed) {
        val u = strand.shownBearing / PI
        top.x = cx + u * span.toDouble()
        top.y = height * (TOP + SAG * u * u - BREATH * lift)
        top.z = 0.0
        top.scale = 1.0
        val length = height * (SHORTEST + LONGER * strand.shownReach)
        bead.x = top.x + length * sin(swing)
        bead.y = top.y + length * cos(swing)
        bead.z = 0.0
        bead.scale = 1.0
    }

    override fun anchor(out: Placed) {
        out.x = cx.toDouble()
        out.y = height * FOOT
        out.z = 0.0
        out.scale = 1.0
    }

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitFlatHaze(scene, light, dim, sat, cx, height / 2, unit, out)

    private companion object {
        /** The arc spans this share of the width. */
        const val FILL = 0.92f

        /** The arc's middle hangs this share of the height down, its ends [SAG] lower, breathing [BREATH]. */
        const val TOP = 0.08
        const val SAG = 0.1
        const val BREATH = 0.012

        /** The shortest strand is this share of the height, the nearest [LONGER] more. */
        const val SHORTEST = 0.14
        const val LONGER = 0.56

        /** Our own node stands this share of the height down, below the longest strand. */
        const val FOOT = 0.95
        const val MIN_BEAD_DP = 1.5f
    }
}

/**
 * The strands as a viewer standing on the anchor sees them ([SpatialLayout]'s axes: x east, y up, north at -z): each
 * hangs from above head height at its true bearing, nearer the nearer its node, and swings across the line of sight so
 * the sway reads from where the viewer stands.
 */
internal class RingLoom : Loom {
    override val unit = SpatialLayout.SIZE_METERS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val minBead = 0f

    override fun hang(strand: Strand, swing: Double, lift: Double, top: Placed, bead: Placed) {
        val east = sin(strand.shownBearing)
        val north = cos(strand.shownBearing)
        val d = SpatialLayout.distance(1 - strand.shownReach * NEAREST_SPAN)
        top.x = east * d
        top.y = TOP_METERS + BREATH_METERS * lift
        top.z = -north * d
        top.scale = 1.0
        val length = SHORTEST_METERS + LONGER_METERS * strand.shownReach
        // Across the line of sight: east turned a quarter clockwise, seen from above.
        val across = length * sin(swing)
        bead.x = top.x + north * across
        bead.y = top.y - length * cos(swing)
        bead.z = top.z + east * across
        bead.scale = 1.0
    }

    override fun anchor(out: Placed) {
        out.x = 0.0
        out.y = 0.0
        out.z = 0.0
        out.scale = 1.0
    }

    @Suppress("LongParameterList")
    override fun haze(
        scene: SceneModel,
        light: SceneLight,
        dim: Float,
        sat: Double,
        instance: VisualInstance,
        atmosphere: VisualAtmosphere,
        out: DisplayList,
    ) = atmosphere.emitSpatialHaze(scene, light, dim, sat, instance, out)

    private companion object {
        /** Reach 1 is the disc's innermost place ([DiscLayout] keeps every node at least 0.12 from the centre). */
        const val NEAREST_SPAN = 0.88

        /** The strands hang from this high, breathing [BREATH_METERS] up or down... */
        const val TOP_METERS = 2.6
        const val BREATH_METERS = 0.04

        /** ...the shortest this long and the nearest [LONGER_METERS] more, its bead at about chest height. */
        const val SHORTEST_METERS = 0.25
        const val LONGER_METERS = 1.3
    }
}
