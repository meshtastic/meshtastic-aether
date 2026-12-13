package org.meshtastic.aether.visual

import kotlin.math.PI
import kotlin.math.TAU
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a view builds the hearth: a fire on a dark hearth floor across a flat frame's pixels ([FlatHearth]) or a fire
 * pit in metres on the floor ahead of a viewer ([PitHearth]). The coals are the unit disc as [DiscLayout] lays it out
 * (x east, y south); the fire stands at [fire]'s `across` -1..1 of the firebox and `up` 0..1 of its height.
 */
/** The flat hearth's coal band and firebox half widths in hearth units; the pit keeps the same proportion. */
internal const val COAL_SPAN = 0.72
internal const val FIRE_SPAN = 0.78

internal interface Hearth {
    /** The hearth's size for sprites and rings. */
    val unit: Float

    /** One dp of stroke. */
    val dp: Float

    /** Cells of the heat grid a sprite stands for along each axis: the pit samples a coarser sheet. */
    val stride: Int

    /** The coal bed's area as the view sees it, in [unit] squared, which sizes the coals to the mesh. */
    val bedArea: Double

    /** Places a point of the coal bed at disc ([x], [y]) into [out]. */
    fun bed(x: Double, y: Double, out: Placed)

    /** Places a point of the firebox into [out]. */
    fun fire(across: Double, up: Double, out: Placed)

    /** The soft sprite radius of a fire cell when the sheet is [cols] cells across. */
    fun cellRadius(cols: Int): Float

    /**
     * Draws what lies behind the fire as one background group: the light it throws on the floor and the wall, or the
     * fire pit's stone ring and glowing logs, at [fade] opacity and [saturation], with [seconds] flickering and [blaze]
     * lifting it.
     */
    fun frame(out: DisplayList, fade: Float, saturation: Double, seconds: Double, blaze: Double)
}

/**
 * The flat view: a fire burning on a dark hearth, close up, its flames rising from a low mound of coals. The fire's
 * light falls on the floor in front and the wall behind. No stonework: everything seen is lit by the fire.
 */
internal class FlatHearth : Hearth {
    private var cx = 0.0
    private var floor = 0.0

    /** 0..1: how brightly the fire's bed burns this frame, which lights the floor and the wall. */
    var fireLight = 1.0

    override var unit = 0f
        private set
    override var dp = 1f
        private set
    override val stride = 1
    override val bedArea = PI * COAL_SPAN * COAL_DEPTH

    fun begin(width: Float, height: Float, dp: Float) {
        cx = width / 2.0
        floor = height * FLOOR
        unit = minOf(width * WIDE, height * TALL).toFloat()
        this.dp = dp
    }

    /** The bed is a low mound seen from above at a slant, an ellipse with north at its far edge. */
    override fun bed(x: Double, y: Double, out: Placed) {
        val mound = 1 - x * x
        out.x = cx + x * unit * COAL_SPAN
        out.y = floor - unit * (COAL_EDGE + (COAL_LEVEL - COAL_EDGE) * mound) +
            y * unit * COAL_DEPTH * (1 - MOUND_FLAT * x * x)
        out.z = 0.0
        out.scale = 1.0
    }

    override fun fire(across: Double, up: Double, out: Placed) {
        out.x = cx + across * unit * FIRE_SPAN
        val low = (1 - up * FOOT_FADE).coerceAtLeast(0.0)
        out.y = floor - unit * (FIRE_FOOT - FOOT_SAG * across * across * low * low) - up * unit * FIRE_HEIGHT
        out.z = 0.0
        out.scale = 1.0
    }

    override fun cellRadius(cols: Int): Float = (unit * 2 * FIRE_SPAN / cols * CELL_OVERLAP).toFloat()

    override fun frame(out: DisplayList, fade: Float, saturation: Double, seconds: Double, blaze: Double) {
        val u = unit.toDouble()
        val light = LIGHT_FLOOR + (1 - LIGHT_FLOOR) * fireLight
        val wall = ((WALL_ALPHA + WALL_BLAZE * blaze) * light).toFloat().coerceIn(0f, 1f) * fade
        val wallY = (floor - u * (FIRE_FOOT + FIRE_HEIGHT * WALL_UP)).toFloat()
        out.sprite(cx.toFloat(), wallY, 0f, (u * WALL_RADIUS).toFloat(), desaturate(WALL_GLOW, saturation), wall, false)
        // The floor in front catches the light in soft pools, brightest under the fire.
        val pool = (POOL_ALPHA * light).toFloat()
        for (k in -POOLS..POOLS) {
            val alpha = (pool * (1 - POOL_EDGE * abs(k) / POOLS)).toFloat().coerceIn(0f, 1f) * fade
            val x = (cx + k * u * POOL_STEP).toFloat()
            val y = (floor + u * POOL_DROP).toFloat()
            out.sprite(x, y, 0f, (u * POOL_RADIUS).toFloat(), desaturate(FLOOR_GLOW, saturation), alpha, false)
        }
    }

    private companion object {
        const val FLOOR = 0.86
        const val WIDE = 0.30
        const val TALL = 0.5
        const val FIRE_FOOT = -0.03

        /** The foot sinks further into the bed toward its ends, where the mound is lowest, fading by this height. */
        const val FOOT_SAG = 0.07
        const val FOOT_FADE = 8.0
        const val FIRE_HEIGHT = 1.25
        const val COAL_LEVEL = 0.03
        const val COAL_EDGE = 0.0
        const val MOUND_FLAT = 0.5
        const val COAL_DEPTH = 0.2
        const val CELL_OVERLAP = 1.8f

        const val LIGHT_FLOOR = 0.55
        const val WALL_UP = 0.35
        const val WALL_RADIUS = 1.1
        const val WALL_ALPHA = 0.4
        const val WALL_BLAZE = 0.1
        const val WALL_GLOW = 0xFF7A2606.toInt()
        const val FLOOR_GLOW = 0xFF6A2408.toInt()
        const val POOLS = 2
        const val POOL_STEP = 0.45
        const val POOL_DROP = 0.06
        const val POOL_RADIUS = 0.5
        const val POOL_ALPHA = 0.3
        const val POOL_EDGE = 0.5
    }
}

/** The spatial view's fire pit: a bed of coals on the floor ahead of the viewer, to the north, and the fire above. */
internal class PitHearth : Hearth {
    override val unit = RADIUS.toFloat()
    override val dp = SpatialLayout.METERS_PER_DP.toFloat()
    override val stride = 4
    override val bedArea = PI
    private val from = Placed()
    private val to = Placed()

    override fun bed(x: Double, y: Double, out: Placed) {
        out.x = x * RADIUS
        out.y = BED_HEIGHT
        out.z = CENTER_Z + y * RADIUS
        out.scale = 1.0
    }

    override fun fire(across: Double, up: Double, out: Placed) {
        out.x = across * SHEET_HALF
        out.y = SHEET_BOTTOM + up * SHEET_HEIGHT
        out.z = CENTER_Z
        out.scale = 1.0
    }

    override fun cellRadius(cols: Int): Float = (2 * SHEET_HALF / cols * CELL_OVERLAP).toFloat()

    override fun frame(out: DisplayList, fade: Float, saturation: Double, seconds: Double, blaze: Double) {
        val ring = desaturate(STONE_GLOW, saturation)
        for (i in 0 until RING_SEGMENTS) {
            val t0 = TAU * i / RING_SEGMENTS
            val t1 = TAU * (i + 1) / RING_SEGMENTS
            out.line(
                (RADIUS * cos(t0)).toFloat(), BED_HEIGHT.toFloat(), (CENTER_Z + RADIUS * sin(t0)).toFloat(),
                (RADIUS * cos(t1)).toFloat(), BED_HEIGHT.toFloat(), (CENTER_Z + RADIUS * sin(t1)).toFloat(),
                ring, RING_ALPHA * fade, dp * RING_DP,
            )
        }
        val crack = desaturate(LOG_GLOW, saturation)
        val pulse = (1 + LOG_FLICKER * sin(seconds * LOG_RATE)).toFloat()
        for (k in 0 until LOGS) {
            val tilt = (k - 1) * LOG_TILT
            bed(-LOG_LENGTH, -tilt, from)
            bed(LOG_LENGTH, tilt, to)
            out.line(from, to, crack, (LOG_ALPHA * pulse * fade).coerceAtMost(1f), dp * LOG_DP)
        }
    }

    private companion object {
        const val RADIUS = 0.8
        const val FIRE_OVER_COAL = FIRE_SPAN / COAL_SPAN
        const val CENTER_Z = -2.2
        const val BED_HEIGHT = 0.06

        /** The sheet matches the flat firebox over its coal band, so a coal heats the column above it. */
        const val SHEET_HALF = RADIUS * FIRE_OVER_COAL
        const val SHEET_BOTTOM = 0.1
        const val SHEET_HEIGHT = 1.2
        const val CELL_OVERLAP = 1.35

        const val RING_SEGMENTS = 16
        const val RING_ALPHA = 0.45f
        const val RING_DP = 3f
        const val STONE_GLOW = 0xFF8A6A50.toInt()
        const val LOGS = 3
        const val LOG_LENGTH = 0.55
        const val LOG_TILT = 0.3
        const val LOG_ALPHA = 0.5f
        const val LOG_DP = 4f
        const val LOG_RATE = 1.3
        const val LOG_FLICKER = 0.18
        const val LOG_GLOW = 0xFFD2481A.toInt()
    }
}
