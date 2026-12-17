package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

private const val STEP_SLOPE = 3.0

/** The smooth step over 0..1: flat at both ends. */
internal fun smoothstep(t: Double): Double = t * t * (STEP_SLOPE - 2 * t)

/**
 * The fire as a grid of heat, [COLS] across and [ROWS] up, each cell 0..[MAX_HEAT]. Row 0 is the top and the last row
 * is the bed the fire rises from. Each tick the heat rises one row and spreads, every cell taking the average of the
 * cells under it, and cools by a smooth noise map that scrolls up with it, so flames part into tongues that lick and
 * break as they climb. Time moves in fixed [TICKS_PER_SECOND] ticks counted from the seconds fed to [advance], so at a
 * steady blaze the same elapsed time gives the same grid whatever the frame rate. Allocates nothing after construction.
 */
internal class HeatGrid(seed: Long) {
    private val rng = Rng(seed)

    /** Heat by `row * COLS + col`. */
    val cells = IntArray(COLS * ROWS)
    private val next = IntArray(COLS * ROWS)

    /** Heat the embers would add to the bed's cells, per column, set by [clearEmbers] and [addEmber]. */
    private val injected = DoubleArray(COLS)

    /** The bed's low mound: a broad body over the whole width and a hot core standing only in the middle of it. */
    private val body = DoubleArray(COLS)
    private val core = DoubleArray(COLS)

    init {
        for (c in 0 until COLS) {
            val across = (c - CENTER) / (HALF_WIDTH * EDGE)
            val fall = (1 - across * across).coerceAtLeast(0.0)
            body[c] = BODY_SHARE * MAX_HEAT * fall * fall
            core[c] = CORE_SHARE * MAX_HEAT * fall * fall * fall * fall
        }
    }

    /** The fuel under the fire at [KNOTS] points across, each easing toward a target redrawn now and then. */
    private val fuel = DoubleArray(KNOTS) { FUEL_START }
    private val fuelTarget = DoubleArray(KNOTS) { FUEL_START }

    /** How much of the bed's body each of [TONGUES] spots feeds, so the flame rises in uneven tongues. */
    private val tongue = DoubleArray(TONGUES) { FUEL_START }
    private val tongueTarget = DoubleArray(TONGUES) { FUEL_START }

    /** 0..[CONTRAST] cooling by `row * COLS + col` over [MAP_ROWS] rows that wrap, scrolled up a row a tick. */
    private val coolMap = smoothNoise(rng)
    private var scroll = 0
    private var age = 0L

    /** The blaze the fire burns at, easing toward the one fed in so a single packet never pumps one row. */
    private var burning = 0.0
    private val lut = IntArray(MAX_HEAT + 1)
    private var lutSaturation = Double.NaN

    private var seconds = 0.0
    private var done = 0L

    /** 0..1 of the way from the last tick to the next, so a view can rise the flames smoothly between ticks. */
    val phase: Double get() = (seconds * TICKS_PER_SECOND - done).coerceIn(0.0, 1.0)

    /** The bed's mean heat at the last tick over a full bed's, about 0..1: how much light the fire throws. */
    var bedGlow = 0.0
        private set

    /** Live ticks run so far, not counting the warm-up. */
    var ticks = 0L
        private set

    init {
        repeat(WARM_TICKS) { tick(0.0) }
    }

    /** Forgets every ember's heat. */
    fun clearEmbers() = injected.fill(0.0)

    /** Heats the bed at [col] by [glow] 0..1 of an ember's reach; embers in one column add up, easing toward a cap. */
    fun addEmber(col: Int, glow: Double) {
        val c = col.coerceIn(0, COLS - 1)
        val heat = EMBER_HEAT * glow.coerceIn(0.0, 1.0)
        injected[c] += heat
        if (c > 0) injected[c - 1] += heat * EMBER_SIDE
        if (c < COLS - 1) injected[c + 1] += heat * EMBER_SIDE
    }

    /** The heat of the cell at [col], [row]. */
    fun heat(col: Int, row: Int): Int = cells[row * COLS + col]

    /** The hottest cell of the [stride] by [stride] block whose top left is [col], [row]. */
    fun block(col: Int, row: Int, stride: Int): Int {
        var h = 0
        for (r in row until row + stride) for (c in col until col + stride) h = maxOf(h, cells[r * COLS + c])
        return h
    }

    /**
     * Moves the fire on by [dtSeconds] of fire time at [blaze] 0..1. The ticks due are the whole ticks of the total
     * time, so a frame never loses or gains one to rounding; after a pause longer than [MAX_TICKS_PER_FRAME] ticks the
     * fire skips ahead instead of racing to catch up.
     */
    fun advance(dtSeconds: Double, blaze: Double) {
        if (dtSeconds <= 0.0) return
        seconds += dtSeconds
        val due = floor(seconds * TICKS_PER_SECOND + TICK_SLACK).toLong()
        val behind = due - done
        if (behind <= 0L) return
        val run = minOf(behind, MAX_TICKS_PER_FRAME.toLong()).toInt()
        done = due
        repeat(run) {
            tick(blaze)
            ticks++
        }
    }

    /** The colors of heat 0..[MAX_HEAT] as opaque ARGB at [saturation], rebuilt only when it changes. */
    fun colors(saturation: Double): IntArray {
        if (saturation != lutSaturation) {
            lutSaturation = saturation
            for (h in 0..MAX_HEAT) lut[h] = desaturate(blackbody(h), saturation)
        }
        return lut
    }

    private fun tick(blaze: Double) {
        val last = ROWS - 1
        burning += (blaze - burning) * BLAZE_EASE
        val feed = SMOLDER + FEED_BLAZE * burning
        stoke()
        val bed = last * COLS
        var sum = 0L
        for (c in 0 until COLS) {
            val flicker = FEED_LOW + (1 - FEED_LOW) * rng.nextDouble()
            val lit = EMBER_CAP * (1 - exp(-injected[c] / EMBER_CAP))
            val fuelHere = across(fuel, c)
            val fed = body[c] * fuelHere * across(tongue, c) + core[c] * (CORE_FLOOR + (1 - CORE_FLOOR) * fuelHere)
            cells[bed + c] = minOf(MAX_HEAT, (fed * flicker * feed + lit).toInt())
            sum += cells[bed + c]
        }
        bedGlow = sum.toDouble() / (COLS * BED_FULL)
        scroll = (scroll + 1) % MAP_ROWS
        // A slow draught leans the whole fire one way, a fraction of a cell a row, so the flames sway together.
        val wind = WIND_SLOW * sin(age * WIND_SLOW_RATE) + WIND_FAST * sin(age * WIND_FAST_RATE)
        val lean = if (wind < 0) -1 else 1
        val drift = abs(wind).coerceAtMost(1.0)
        val cooling = MAX_COOL / (1 + COOL_BLAZE * burning)
        for (row in 0 until last) {
            val b1 = (row + 1) * COLS
            val b2 = minOf(row + 2, last) * COLS
            val up = (last - row).toDouble() / last
            val rowCool = cooling * (COOL_LOW + COOL_RISE * up)
            val map = ((row + scroll) % MAP_ROWS) * COLS
            for (c in 0 until COLS) {
                val still = rise(b1, b2, c)
                val leaned = rise(b1, b2, (c - lean).coerceIn(0, COLS - 1))
                val rising = still + (leaned - still) * drift
                next[row * COLS + c] = (rising - coolMap[map + c] * rowCool).toInt().coerceAtLeast(0)
            }
        }
        next.copyInto(cells, 0, 0, last * COLS)
        age++
    }

    /** The heat rising into column [m] from rows [b1] and [b2] below: the three cells under it and the one below. */
    private fun rise(b1: Int, b2: Int, m: Int): Double {
        val l = (m - 1).coerceAtLeast(0)
        val r = (m + 1).coerceAtMost(COLS - 1)
        return (cells[b1 + l] + cells[b1 + m] + cells[b1 + r] + cells[b2 + m]).toDouble() / SPREAD
    }

    /** Redraws a knot's fuel now and then and eases every knot toward its own. */
    private fun stoke() {
        for (k in 0 until KNOTS) {
            if (rng.nextDouble() < RESTOKE) fuelTarget[k] = FUEL_LOW + (1 - FUEL_LOW) * rng.nextDouble()
            fuel[k] += (fuelTarget[k] - fuel[k]) * FUEL_EASE
        }
        for (k in 0 until TONGUES) {
            if (rng.nextDouble() < RESTOKE) tongueTarget[k] = TONGUE_LOW + (1 - TONGUE_LOW) * rng.nextDouble()
            tongue[k] += (tongueTarget[k] - tongue[k]) * FUEL_EASE
        }
    }

    private fun across(knots: DoubleArray, c: Int): Double {
        val at = c.toDouble() / (COLS - 1) * (knots.size - 1)
        val k = at.toInt().coerceAtMost(knots.size - 2)
        val t = at - k
        return knots[k] * (1 - t) + knots[k + 1] * t
    }

    companion object {
        const val COLS = 96
        const val ROWS = 60
        const val MAX_HEAT = 255
        const val TICKS_PER_SECOND = 30
        const val WARM_TICKS = 120
        const val MAX_TICKS_PER_FRAME = 8

        /** Heat below this is too faint to draw. */
        const val VISIBLE = 50

        private const val CENTER = 47.5
        private const val HALF_WIDTH = 48.0
        private const val EDGE = 0.9
        private const val KNOTS = 9
        private const val TONGUES = 24
        private const val TONGUE_LOW = 0.2
        private const val BODY_SHARE = 0.7
        private const val CORE_SHARE = 0.45
        private const val CORE_FLOOR = 0.7
        private const val FUEL_START = 0.8
        private const val FUEL_LOW = 0.25
        private const val RESTOKE = 0.04
        private const val FUEL_EASE = 0.12
        private const val FEED_LOW = 0.85

        /** The share of the old full bed the fire keeps with nothing feeding it: a low smolder that never goes out. */
        private const val SMOLDER = 0.5

        /** What a full blaze adds to the smolder, so a busy mesh burns about twice the bed's heat of a quiet one. */
        private const val FEED_BLAZE = 0.6
        private const val BLAZE_EASE = 0.08

        /** The heat a fully glowing ember feeds the bed under it, before [emberShare]. */
        private const val EMBER_HEAT = 300.0

        /** The share of an ember's heat that also reaches each neighbor column, so a lone flame has width. */
        private const val EMBER_SIDE = 0.5

        /** The most heat a column's embers add, which their sum eases toward and never reaches. */
        private const val EMBER_CAP = 260.0

        /** The mesh size up to which every ember feeds the fire in full. */
        private const val FULL_SHARE_NODES = 10

        /** How fast an ember's share falls as the mesh outgrows [FULL_SHARE_NODES]: a little under inversely. */
        private const val SHARE_FALL = 0.75

        /** A column's embers add to a bed of at most [MAX_HEAT]; a busy mesh's share of each ember is smaller. */
        fun emberShare(nodes: Int): Double =
            if (nodes <= FULL_SHARE_NODES) 1.0 else (FULL_SHARE_NODES.toDouble() / nodes).pow(SHARE_FALL)

        private const val SPREAD = 4
        private const val MAX_COOL = 15.0
        private const val COOL_BLAZE = 0.45
        private const val COOL_LOW = 0.3
        private const val COOL_RISE = 1.3
        private const val WIND_SLOW = 0.22
        private const val WIND_SLOW_RATE = 0.011
        private const val WIND_FAST = 0.1
        private const val WIND_FAST_RATE = 0.047
        private const val TICK_SLACK = 1e-6

        /** The cooling map's rows, a whole number of each octave's lattice so it wraps without a seam. */
        private const val MAP_ROWS = 4 * ROWS
        private const val COARSE_X = 6
        private const val COARSE_Y = 24
        private const val FINE_X = 3
        private const val FINE_Y = 12
        private const val BED_FULL = 110.0
        private const val FINE_WEIGHT = 0.4
        private const val CONTRAST = 1.7

        /**
         * Two octaves of value noise across [COLS] and down [MAP_ROWS], each cell tall and narrow so the gaps it cuts
         * rise as long seams between tongues, wrapping top to bottom and squared for contrast.
         */
        private fun smoothNoise(rng: Rng): FloatArray {
            val map = FloatArray(COLS * MAP_ROWS)
            for (octave in 0..1) {
                val spanX = if (octave == 0) COARSE_X else FINE_X
                val spanY = if (octave == 0) COARSE_Y else FINE_Y
                val weight = if (octave == 0) 1 - FINE_WEIGHT else FINE_WEIGHT
                val across = COLS / spanX + 2
                val down = MAP_ROWS / spanY
                val lattice = DoubleArray(across * down) { rng.nextDouble() }
                for (row in 0 until MAP_ROWS) {
                    for (c in 0 until COLS) {
                        val gy = row.toDouble() / spanY
                        val gx = c.toDouble() / spanX
                        val y0 = gy.toInt()
                        val x0 = gx.toInt()
                        val ty = smoothstep(gy - y0)
                        val tx = smoothstep(gx - x0)
                        val ya = (y0 % down) * across
                        val yb = ((y0 + 1) % down) * across
                        val top = lattice[ya + x0] * (1 - tx) + lattice[ya + x0 + 1] * tx
                        val bottom = lattice[yb + x0] * (1 - tx) + lattice[yb + x0 + 1] * tx
                        map[row * COLS + c] += (weight * (top * (1 - ty) + bottom * ty)).toFloat()
                    }
                }
            }
            for (i in map.indices) map[i] = (map[i] * map[i] * CONTRAST).toFloat()
            return map
        }

        private const val DEEP_RED = 0xFF7A1002.toInt()
        private const val RED = 0xFFB8300C.toInt()
        private const val ORANGE = 0xFFF57418.toInt()
        private const val YELLOW = 0xFFFFA428.toInt()
        private const val GOLD = 0xFFFFD478.toInt()
        private const val WHITE = 0xFFFFF6E6.toInt()
        private const val RED_AT = 60
        private const val ORANGE_AT = 110
        private const val YELLOW_AT = 165
        private const val GOLD_AT = 215

        /** Blackbody colors from a dull red through orange and yellow to gold, and a near white at the hottest. */
        private fun blackbody(h: Int): Int = when {
            h < RED_AT -> DisplayList.mix(DEEP_RED, RED, h / RED_AT.toFloat())
            h < ORANGE_AT -> DisplayList.mix(RED, ORANGE, (h - RED_AT) / (ORANGE_AT - RED_AT).toFloat())
            h < YELLOW_AT -> DisplayList.mix(ORANGE, YELLOW, (h - ORANGE_AT) / (YELLOW_AT - ORANGE_AT).toFloat())
            h < GOLD_AT -> DisplayList.mix(YELLOW, GOLD, (h - YELLOW_AT) / (GOLD_AT - YELLOW_AT).toFloat())
            else -> DisplayList.mix(GOLD, WHITE, (h - GOLD_AT) / (MAX_HEAT - GOLD_AT).toFloat())
        }
    }
}
