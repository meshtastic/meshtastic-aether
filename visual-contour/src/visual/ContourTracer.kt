package org.meshtastic.aether.visual

/**
 * Traces one level of an [AltitudeField] as line segments by marching squares, over the cells a [Ground] draws, and
 * adds them to a [DisplayList]. Keeps the cell it is on in its own fields, so a trace allocates nothing.
 */
internal class ContourTracer {
    private val a = Placed()
    private val b = Placed()

    private lateinit var field: AltitudeField
    private lateinit var ground: Ground
    private lateinit var out: DisplayList
    private var tint = 0
    private var alpha = 0f
    private var width = 0f

    // The cell being traced: its column and row, its corners' altitudes and the level and its height 0..1.
    private var ci = 0
    private var cj = 0
    private var va = 0.0
    private var vb = 0.0
    private var vc = 0.0
    private var vd = 0.0
    private var level = 0.0
    private var height = 0.0

    /** Adds the line at [altitude], [h] of the range, in [tint] at [alpha] and [width]. */
    @Suppress("LongParameterList") // One call per level; a holder object would be one more thing to keep in step.
    fun trace(
        field: AltitudeField,
        ground: Ground,
        altitude: Double,
        h: Double,
        tint: Int,
        alpha: Float,
        width: Float,
        out: DisplayList,
    ) {
        this.field = field
        this.ground = ground
        this.out = out
        this.tint = tint
        this.alpha = alpha
        this.width = width
        level = altitude
        height = h
        val n = field.size
        val s = ground.stride
        for (j in 0 until n - 1 step s) {
            for (i in 0 until n - 1 step s) {
                if (ground.cells[j * (n - 1) + i]) cell(i, j)
            }
        }
    }

    /** The segments the line makes across the cell whose north-west corner is grid point [i], [j]. */
    private fun cell(i: Int, j: Int) {
        val n = field.size
        val s = ground.stride
        val v = field.current
        va = v[j * n + i]
        vb = v[j * n + i + s]
        vc = v[(j + s) * n + i + s]
        vd = v[(j + s) * n + i]
        ci = i
        cj = j
        var case = 0
        if (va >= level) case = case or A
        if (vb >= level) case = case or B
        if (vc >= level) case = case or C
        if (vd >= level) case = case or D
        when (case) {
            0, ALL -> Unit
            A, ALL xor A -> segment(LEFT, TOP)
            B, ALL xor B -> segment(TOP, RIGHT)
            C, ALL xor C -> segment(RIGHT, BOTTOM)
            D, ALL xor D -> segment(BOTTOM, LEFT)
            A or B, C or D -> segment(LEFT, RIGHT)
            B or C, A or D -> segment(TOP, BOTTOM)
            else -> saddle(case)
        }
    }

    /** Two opposite corners high: the middle of the cell says which pair the high ground joins. */
    private fun saddle(case: Int) {
        val middleHigh = (va + vb + vc + vd) / CORNERS >= level
        if (middleHigh == (case == A or C)) {
            segment(TOP, RIGHT)
            segment(BOTTOM, LEFT)
        } else {
            segment(LEFT, TOP)
            segment(RIGHT, BOTTOM)
        }
    }

    private fun segment(from: Int, to: Int) {
        crossing(from, a)
        crossing(to, b)
        out.line(a, b, tint, alpha, width)
    }

    /** Places where the line crosses [side] of the cell into [at]. */
    private fun crossing(side: Int, at: Placed) {
        val x0 = field.coordinate(ci)
        val x1 = field.coordinate(ci + ground.stride)
        val y0 = field.coordinate(cj)
        val y1 = field.coordinate(cj + ground.stride)
        when (side) {
            TOP -> ground.place(x0 + (x1 - x0) * cross(va, vb), y0, height, at)
            RIGHT -> ground.place(x1, y0 + (y1 - y0) * cross(vb, vc), height, at)
            BOTTOM -> ground.place(x0 + (x1 - x0) * cross(vd, vc), y1, height, at)
            else -> ground.place(x0, y0 + (y1 - y0) * cross(va, vd), height, at)
        }
    }

    /** How far from the corner at [from] toward the one at [to] the side reaches the level. */
    private fun cross(from: Double, to: Double): Double =
        if (from == to) HALF else ((level - from) / (to - from)).coerceIn(0.0, 1.0)

    private companion object {
        // Corners clockwise from the north-west, and the sides clockwise from the north.
        const val A = 1
        const val B = 2
        const val C = 4
        const val D = 8
        const val ALL = 15
        const val CORNERS = 4
        const val TOP = 0
        const val RIGHT = 1
        const val BOTTOM = 2
        const val LEFT = 3
        const val HALF = 0.5
    }
}
