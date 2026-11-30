package org.meshtastic.aether.visual

import kotlin.math.hypot

/**
 * Where a view lays the map: a flat frame's pixels ([FlatGround]) or terraces of metres around a viewer
 * ([SpatialGround]).
 */
internal abstract class Ground(size: Int, val stride: Int) {
    /** One disc radius, for ring sizes. */
    abstract val unit: Float

    /** One dp of stroke. */
    abstract val dp: Float

    /** Which grid cells, row by row, this view draws lines in; only every [stride]th row and column is read. */
    val cells = BooleanArray((size - 1) * (size - 1))

    /** Places disc point [x] east, [y] south at [height] 0..1 of the terrain's range into [out]. */
    abstract fun place(x: Double, y: Double, height: Double, out: Placed)

    /** Places our own node, the anchor, into [out]. */
    abstract fun anchor(out: Placed)

    /** Places the end of a line that runs from [from] to the anchor into [out]; the anchor itself unless overridden. */
    open fun anchorToward(from: Placed, out: Placed) = anchor(out)

    /** How far a node's mark stands above the ground at glow [g] 0..1, in the view's units; 0 for a flat ring. */
    abstract fun stake(g: Float): Float

    /** Marks the cells whose centre passes [keep] (disc x, y). */
    protected fun mark(size: Int, keep: (Double, Double) -> Boolean) {
        val step = 2 * AltitudeField.EXTENT / (size - 1)
        for (j in 0 until size - 1 step stride) {
            for (i in 0 until size - 1 step stride) {
                val x = -AltitudeField.EXTENT + (i + HALF * stride) * step
                val y = -AltitudeField.EXTENT + (j + HALF * stride) * step
                cells[j * (size - 1) + i] = keep(x, y)
            }
        }
    }

    private companion object {
        const val HALF = 0.5
    }
}

/** The flat map seen from above, the disc stretched to fill most of the frame and the lines running to its edges. */
internal class FlatGround(size: Int) : Ground(size, stride = 1) {
    private var cx = 0f
    private var cy = 0f
    private var rx = 0f
    private var ry = 0f

    override var unit = 0f
        private set
    override var dp = 1f
        private set

    init {
        mark(size) { _, _ -> true }
    }

    fun begin(width: Float, height: Float, dp: Float) {
        cx = width / 2
        cy = height / 2
        rx = width / 2 * FILL
        ry = height / 2 * FILL
        unit = minOf(rx, ry)
        this.dp = dp
    }

    override fun place(x: Double, y: Double, height: Double, out: Placed) {
        out.x = cx + x * rx
        out.y = cy + y * ry
        out.z = 0.0
        out.scale = 1.0
    }

    override fun anchor(out: Placed) = place(0.0, 0.0, 0.0, out)

    override fun stake(g: Float) = 0f

    private companion object {
        const val FILL = 0.9f
    }
}

/**
 * The map around a viewer standing on the anchor ([SpatialLayout]'s axes: x east, y up, north at -z), each line at
 * its height between shin and waist, low enough that the far side is seen from above, with a clearing round the
 * viewer so nothing passes through them. It traces every other grid point, cells about 0.26 m across, which keeps a
 * busy terrain's lines within what a headset draws in one frame.
 */
internal class SpatialGround(size: Int) : Ground(size, stride = 2) {
    override val unit = RADIUS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()

    init {
        mark(size) { x, y -> hypot(x, y) in CLEARING..1.0 }
    }

    override fun place(x: Double, y: Double, height: Double, out: Placed) {
        out.x = x * RADIUS
        out.y = BASE + height.coerceIn(0.0, 1.0) * RISE
        out.z = y * RADIUS
        out.scale = 1.0
    }

    override fun anchor(out: Placed) {
        out.x = 0.0
        out.y = 0.0
        out.z = 0.0
        out.scale = 1.0
    }

    /**
     * A line to the anchor stops at the clearing's edge, at the lowest line's height, rather than running to the
     * viewer's feet where every such line would meet under their eyes.
     */
    override fun anchorToward(from: Placed, out: Placed) {
        val d = hypot(from.x, from.z)
        val k = if (d < TINY) 0.0 else CLEARING * RADIUS / d
        out.x = from.x * k
        out.y = BASE
        out.z = if (d < TINY) -CLEARING * RADIUS else from.z * k
        out.scale = 1.0
    }

    override fun stake(g: Float) = STAKE + STAKE_GROWTH * g

    private companion object {
        const val TINY = 1e-6

        /** The disc's rim, metres from the viewer. */
        const val RADIUS = 3.6

        /** The lowest line's height and how far above it the highest stands. */
        const val BASE = 0.15
        const val RISE = 0.75

        /** No line comes nearer the viewer than this share of the radius. */
        const val CLEARING = 0.14
        const val STAKE = 0.05f
        const val STAKE_GROWTH = 0.15f
    }
}
