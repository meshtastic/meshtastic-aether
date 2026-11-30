package org.meshtastic.aether.visual

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot

/**
 * The terrain the contour lines trace: a square grid over the disc and a margin past it, each point the altitude the
 * nearby nodes report, weighted by how near they are, settling to the mesh's mean altitude where no node is near. Near
 * the rim it falls away to the lowest altitude reported, so the terrain is an island and every line closes on itself
 * inside the disc instead of ending at its edge. The
 * drawn terrain ([current]) eases toward the latest ([target]) over several seconds, so a node that joins or moves
 * reshapes the lines slowly, and [drift] creeps every line uphill one spacing every [SECONDS_PER_LEVEL].
 */
internal class AltitudeField(val size: Int = GRID) {
    /** The terrain the latest layout asks for, in metres, row by row from the north-west corner. */
    private val target = DoubleArray(size * size)
    private val weights = DoubleArray(size * size)

    /** The terrain drawn now, easing toward [target]. */
    val current = DoubleArray(size * size)

    /** The lowest and highest drawn altitude inside the disc; equal while no node reports one. */
    var low = 0.0
        private set
    var high = 0.0
        private set

    /** Line spacings crept so far; only its fraction moves a line, its whole part keeps each line's identity. */
    var drift = 0.0
        private set

    private var shaped = false

    /** The disc coordinate of grid column or row [i]. */
    fun coordinate(i: Int): Double = -EXTENT + 2 * EXTENT * i / (size - 1)

    /** Whether any node, our own included, reported an altitude at the last [rebuild]; no lines are drawn without. */
    var reported = false
        private set

    private var sum = 0.0
    private var n = 0
    private var lowest = Double.MAX_VALUE

    /**
     * Shapes [target] from the altitudes the nodes of [scene] report, each at its [Mark]'s place, and our own node's
     * at the centre when the layout is centred on it.
     */
    fun rebuild(scene: SceneModel) {
        target.fill(0.0)
        weights.fill(0.0)
        sum = 0.0
        n = 0
        lowest = Double.MAX_VALUE
        for (o in scene.orbs) {
            val mark = o.visualState(ContourVisual) as? Mark
            val altitude = o.position?.altitudeM
            if (mark != null && mark.placed && altitude != null) sample(mark.x, mark.y, altitude.toDouble())
        }
        scene.origin?.altitudeM?.let { sample(0.0, 0.0, it.toDouble()) }
        reported = n > 0
        val mean = if (n == 0) 0.0 else sum / n
        for (k in target.indices) target[k] = (target[k] + BACKGROUND_WEIGHT * mean) / (weights[k] + BACKGROUND_WEIGHT)
        if (n > 0) shore(lowest)
        if (!shaped && n > 0) {
            target.copyInto(current)
            measure()
            shaped = true
        }
    }

    private fun sample(x: Double, y: Double, altitude: Double) {
        splat(x, y, altitude)
        sum += altitude
        n++
        lowest = minOf(lowest, altitude)
    }

    /** Lowers [target] toward [lowest] across the disc's outer band, to [lowest] itself at the rim and past it. */
    private fun shore(lowest: Double) {
        for (j in 0 until size) {
            for (i in 0 until size) {
                val t = ((hypot(coordinate(i), coordinate(j)) - SHORE) / (1 - SHORE)).coerceIn(0.0, 1.0)
                // Smoothstep, so the slope starts and ends flat and no line bunches where the fall begins.
                val fall = t * t * (SMOOTH_A - SMOOTH_B * t)
                target[j * size + i] += (lowest - target[j * size + i]) * fall
            }
        }
    }

    /** Adds one node's [altitude] at disc point [x], [y] to the grid points within reach, weighted by nearness. */
    private fun splat(x: Double, y: Double, altitude: Double) {
        val step = 2 * EXTENT / (size - 1)
        val reach = (KERNEL_REACH * SIGMA / step).toInt() + 1
        val ci = ((x + EXTENT) / step).toInt()
        val cj = ((y + EXTENT) / step).toInt()
        for (j in (cj - reach).coerceAtLeast(0)..(cj + reach).coerceAtMost(size - 1)) {
            val dy = coordinate(j) - y
            for (i in (ci - reach).coerceAtLeast(0)..(ci + reach).coerceAtMost(size - 1)) {
                val dx = coordinate(i) - x
                val d2 = dx * dx + dy * dy
                // Past the kernel's reach the weight is too small to move a line.
                val w = if (d2 > KERNEL_REACH * KERNEL_REACH * SIGMA * SIGMA) 0.0 else exp(-d2 / (2 * SIGMA * SIGMA))
                target[j * size + i] += w * altitude
                weights[j * size + i] += w
            }
        }
    }

    /** Eases the drawn terrain toward the latest by [dtSeconds] and, when [creep], creeps the lines on. */
    fun step(dtSeconds: Double, creep: Boolean = true) {
        if (dtSeconds <= 0) return
        val k = 1 - exp(-dtSeconds / EASE_SECONDS)
        for (i in current.indices) current[i] += (target[i] - current[i]) * k
        if (creep) drift += dtSeconds / SECONDS_PER_LEVEL
        measure()
    }

    /** The drawn altitude at disc point [x], [y], between the four grid points around it. */
    fun at(x: Double, y: Double): Double {
        val step = 2 * EXTENT / (size - 1)
        val gx = ((x + EXTENT) / step).coerceIn(0.0, size - 1.0)
        val gy = ((y + EXTENT) / step).coerceIn(0.0, size - 1.0)
        val i = floor(gx).toInt().coerceAtMost(size - 2)
        val j = floor(gy).toInt().coerceAtMost(size - 2)
        val fx = gx - i
        val fy = gy - j
        val top = current[j * size + i] * (1 - fx) + current[j * size + i + 1] * fx
        val bottom = current[(j + 1) * size + i] * (1 - fx) + current[(j + 1) * size + i + 1] * fx
        return top * (1 - fy) + bottom * fy
    }

    /** [altitude] as a share of the drawn range, 0 at [low] and 1 at [high]; the middle while the terrain is flat. */
    fun height(altitude: Double): Double =
        if (high - low < FLAT_METERS) HALF else ((altitude - low) / (high - low)).coerceIn(0.0, 1.0)

    private fun measure() {
        var lo = Double.MAX_VALUE
        var hi = -Double.MAX_VALUE
        for (j in 0 until size) {
            val y = coordinate(j)
            for (i in 0 until size) {
                if (hypot(coordinate(i), y) > 1) continue
                val v = current[j * size + i]
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
        }
        low = lo
        high = hi
    }

    companion object {
        /** Grid points along each side. */
        const val GRID = 57

        /** The grid reaches this far past the disc's rim, so a wide flat frame is covered edge to edge. */
        const val EXTENT = 1.12

        /** A terrain whose range is under this many metres is flat and draws no lines. */
        const val FLAT_METERS = 1.0

        /** How far a node's altitude reaches, in disc radii. */
        private const val SIGMA = 0.08
        private const val KERNEL_REACH = 3.0

        /** How strongly the mean altitude holds where no node is near, against a node's weight of 1 on its spot. */
        private const val BACKGROUND_WEIGHT = 0.05
        private const val EASE_SECONDS = 8.0

        /** The share of the radius where the terrain starts falling away to the shore at the rim. */
        private const val SHORE = 0.8
        private const val SMOOTH_A = 3.0
        private const val SMOOTH_B = 2.0
        const val SECONDS_PER_LEVEL = 45.0
        private const val HALF = 0.5
    }
}
