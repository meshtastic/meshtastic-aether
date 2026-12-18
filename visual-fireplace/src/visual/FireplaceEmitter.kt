package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.TAU
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fills a [DisplayList] with the hearth through a [Hearth]: the backdrop and the fire's light, the heat grid's fire as
 * soft sprites with a glow under each node's coal and a tint of a heard node's color above it, the coals, the heart of
 * the fire for our own node, and sparks from a node's coal when it is heard. Draws only the nodes
 * [SceneModel.handover] gives [instance], and allocates nothing on a steady frame.
 */
internal class FireplaceEmitter(private val instance: FireplaceInstance) {
    private val colors = SceneColors()
    private val a = Placed()
    private val b = Placed()
    private var dim = 1f
    private var sat = 1.0
    private var palette = IntArray(0)

    /** How big each coal is this frame against its base size, by how many there are to fit in the bed. */
    private var shrink = 1.0

    /** How strongly each column of the fire takes on a heard node's color this frame, and that color. */
    private val tint = FloatArray(HeatGrid.COLS)
    private val tintColor = IntArray(HeatGrid.COLS)

    /** A fixed offset for each cell, a fraction of a cell either way, so the flat view's fire shows no lattice. */
    private val jitter = FloatArray(HeatGrid.COLS * HeatGrid.ROWS * 2).also { j ->
        val rng = Rng(JITTER_SEED)
        for (i in j.indices) j[i] = ((rng.nextDouble() * 2 - 1) * JITTER).toFloat()
    }

    fun emit(scene: SceneModel, light: SceneLight, hearth: Hearth, out: DisplayList) {
        colors.use(light)
        out.clear()
        dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        palette = instance.grid.colors(sat)
        val bedDp = hearth.bedArea * hearth.unit * hearth.unit / (hearth.dp * hearth.dp)
        shrink = coalScale(scene.orbs.size, bedDp)
        val atmo = instance.atmosphere
        atmo.emitBackdrop(light, dim, sat, out)
        val flat = hearth is FlatHearth
        if (hearth is FlatHearth) {
            hearth.fireLight = instance.grid.bedGlow
            hearth.fire(0.0, HAZE_UP, a)
            atmo.emitFlatHaze(scene, light, dim, sat, a.x.toFloat(), a.y.toFloat(), hearth.unit, out)
        } else {
            atmo.emitSpatialHaze(scene, light, dim, sat, instance, out)
        }
        val fade = dim * scene.handover.share(instance)
        hearth.frame(out, fade, sat, instance.seconds, instance.blaze)
        out.endGroup(ScenePasses.BACKGROUND)
        tints(scene)
        fire(scene, hearth, flat, fade, out)
        coals(scene, hearth, flat, out)
        heart(scene, light, hearth, out)
        sparks(scene, hearth, out)
    }

    /**
     * The fire as one low-resolution group: a soft sprite for every cell hot enough to show, nearly opaque once it is
     * past a thin fringe so the palette carries the falloff, rising smoothly between ticks; in the flat view a bloom
     * at the fire's foot and a glow under each coal.
     */
    private fun fire(scene: SceneModel, hearth: Hearth, flat: Boolean, fade: Float, out: DisplayList) {
        val grid = instance.grid
        val stride = hearth.stride
        val radius = hearth.cellRadius(HeatGrid.COLS / stride)
        val lift = grid.phase
        if (flat) {
            hearth.fire(0.0, 0.0, a)
            out.sprite(a, hearth.unit * BLOOM_RADIUS, palette[BLOOM_HEAT], (BLOOM_ALPHA * fade).coerceIn(0f, 1f), false)
        }
        for (row in 0 until HeatGrid.ROWS step stride) {
            for (col in 0 until HeatGrid.COLS step stride) {
                val h = grid.block(col, row, stride)
                if (h < HeatGrid.VISIBLE) continue
                val j = if (flat) (row * HeatGrid.COLS + col) * 2 else -1
                val dx = if (j >= 0) jitter[j] else 0f
                val dy = if (j >= 0) jitter[j + 1] else 0f
                // The bed is fed in place each tick, not risen into, so it keeps still between ticks.
                val rise = if (row + stride >= HeatGrid.ROWS) 0.0 else lift
                val up = 1.0 - (row + stride / 2.0 + dy - rise) / HeatGrid.ROWS
                hearth.fire((col + stride / 2.0 + dx) / HeatGrid.COLS * 2 - 1, up, a)
                val alpha = if (flat) {
                    edge(h) * feather(HeatGrid.ROWS - 1 - row)
                } else {
                    minOf(1f, h / PIT_SOLID_HEAT) * PIT_ALPHA
                }
                // A heard node's color is strongest at the flames' foot and burns off as they rise.
                val mid = col + stride / 2
                val k = tint[mid] * (1 - up).toFloat().coerceIn(0f, 1f)
                val color = if (k > 0f) DisplayList.mix(palette[h], tintColor[mid], k) else palette[h]
                out.sprite(a, radius, color, (alpha * fade).coerceIn(0f, 1f), false)
            }
        }
        if (flat) coalGlows(scene, hearth, fade, out)
        out.endGroup(ScenePasses.HALOS, lowResSoft = true)
    }

    /**
     * A heard node colors the glow under its coal and the fire over it, most at its column and fading out to either
     * side as its spark fades.
     */
    private fun tints(scene: SceneModel) {
        tint.fill(0f)
        for (r in scene.ripples) {
            val heart = r.node == scene.anchor?.node
            val coal = if (heart) null else scene.orb(r.node)?.visualState(FireplaceVisual) as? Coal
            if (!scene.handover.draws(instance, r.node) || (!heart && coal == null)) continue
            val c = fireColumn(coal?.shownX ?: 0.0)
            val t = scene.progress(r).toFloat().coerceIn(0f, 1f)
            val amount = (1 - t) * r.strength.coerceIn(0f, 1f) * TINT_MAX
            val color = desaturate(colors.node(r.node), sat)
            for (d in -TINT_REACH..TINT_REACH) {
                val col = c + d
                val a = amount * (1 - abs(d) / (TINT_REACH + 1f))
                if (col in 0 until HeatGrid.COLS && a > tint[col]) {
                    tint[col] = a
                    tintColor[col] = color
                }
            }
        }
    }

    private fun coalGlows(scene: SceneModel, hearth: Hearth, fade: Float, out: DisplayList) {
        for (o in scene.orbs) {
            val coal = o.visualState(FireplaceVisual) as? Coal
            if (coal == null || !scene.handover.draws(instance, o.node)) continue
            hearth.bed(coal.shownX, coal.shownY, a)
            val g = scene.glow(o)
            val c = fireColumn(coal.shownX)
            val heat = palette[(COAL_HEAT + COAL_HEAT_GLOW * g).toInt().coerceAtMost(HeatGrid.MAX_HEAT)]
            val color = if (tint[c] > 0f) DisplayList.mix(heat, tintColor[c], tint[c]) else heat
            val alpha = ((GLOW_FLOOR + GLOW_LIFT * g) * fade).toFloat().coerceIn(0f, 1f)
            out.sprite(a, (hearth.dp * (GLOW_DP + GLOW_DP_LIFT * g) * shrink).toFloat(), color, alpha, false)
        }
    }

    /**
     * One crisp coal for each node, smaller the more there are: a dark red ember around a glowing core with a little of
     * the node's color, and a thin rim in that color. A heard coal flares white hot and cools back through its node's
     * color, its rim bright while it is hot; the bed is seen from above, so nearer coals are a little larger.
     */
    private fun coals(scene: SceneModel, hearth: Hearth, flat: Boolean, out: DisplayList) {
        for (o in scene.orbs) {
            val coal = o.visualState(FireplaceVisual) as? Coal
            if (coal == null || !scene.handover.draws(instance, o.node)) continue
            hearth.bed(coal.shownX, coal.shownY, a)
            val g = scene.glow(o)
            val flicker = 1 + CORE_FLICKER * sin(coal.phase + TAU * coal.rate * instance.seconds)
            val heat = ((COAL_HEAT + COAL_HEAT_GLOW * g) * flicker).toInt().coerceIn(0, HeatGrid.MAX_HEAT)
            val near = if (flat) 1 + NEAR_SCALE * coal.shownY else 1.0
            val r = radiusOf(hearth, g, shrink * near)
            val own = desaturate(colors.node(o.node), sat)
            val h = heard(g)
            val tintShare = NODE_TINT + (NODE_TINT_HEARD - NODE_TINT) * (2 * h).coerceAtMost(1.0).toFloat()
            val hot = smoothstep(((h - WHITE_FROM) / (1 - WHITE_FROM)).coerceIn(0.0, 1.0)).toFloat()
            val core = DisplayList.mix(DisplayList.mix(palette[heat], own, tintShare), palette[HeatGrid.MAX_HEAT], hot)
            out.sprite(a, r.toFloat(), DisplayList.mix(ASH_RED, palette[heat], ASH_GLOW), dim, false)
            out.sprite(a, (r * CORE_SHARE).toFloat(), core, dim, true)
            val rim = ((RIM_IDLE + (1 - RIM_IDLE) * h) * dim).toFloat().coerceIn(0f, 1f)
            out.ring(a, (r * NODE_RIM).toFloat(), hearth.dp * NODE_RIM_DP, own, rim, dashes = 0)
        }
        out.endGroup(ScenePasses.CORES)
    }

    /** Our own node is the heart of the fire: the hottest coal, in the middle of the bed, ringed in its color. */
    private fun heart(scene: SceneModel, light: SceneLight, hearth: Hearth, out: DisplayList) {
        val anchor = scene.anchor
        if (anchor != null && scene.handover.draws(instance, anchor.node)) {
            val breath = instance.atmosphere.anchorBreath
            hearth.bed(0.0, 0.0, a)
            val radius = hearth.dp * (HEART_DP + HEART_BREATH_DP * breath)
            out.sprite(a, radius.toFloat(), palette[HeatGrid.MAX_HEAT], dim, true)
            val ring = (radius * HEART_RING).toFloat()
            val color = colors.anchor(scene, light)
            out.ring(a, ring, hearth.dp * HEART_RING_DP, color, HEART_RING_ALPHA * dim, dashes = 0)
        }
        out.endGroup(ScenePasses.ANCHOR)
    }

    /** A packet throws a spark up from its node's coal in the node's color, cooling to red as it climbs and fades. */
    private fun sparks(scene: SceneModel, hearth: Hearth, out: DisplayList) {
        for (r in scene.ripples) {
            if (!scene.handover.draws(instance, r.node) || !place(scene, r.node, hearth, a)) continue
            val t = scene.progress(r).toFloat().coerceIn(0f, 1f)
            val spread = scene.spread(r)
            val fade = ((1 - t) * r.strength).coerceIn(0f, 1f) * dim
            val color = DisplayList.mix(desaturate(colors.node(r.node), sat), palette[SPARK_COOL], t)
            sparkAt(r.startFrame, spread, hearth, b)
            out.sprite(b, hearth.dp * SPARK_DP, color, fade, true)
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    /** Where a spark from the coal at [a] that set off at [startFrame] is once it has climbed [spread] of its way. */
    private fun sparkAt(startFrame: Long, spread: Double, hearth: Hearth, out: Placed) {
        hearth.fire(0.0, 0.0, out)
        val baseX = out.x
        val baseY = out.y
        val baseZ = out.z
        hearth.fire(0.0, spread * SPARK_RISE, out)
        val drift = hearth.unit * SPARK_DRIFT * spread * sin(startFrame.toDouble() + spread * SPARK_WAVES)
        out.x = a.x + out.x - baseX + drift
        out.y = a.y + out.y - baseY
        out.z = a.z + out.z - baseZ
    }

    /** Places [node]'s coal into [out]; our own node sits at the heart. False while the node has no coal. */
    private fun place(scene: SceneModel, node: Long, hearth: Hearth, out: Placed): Boolean {
        val heart = node == scene.anchor?.node
        val coal = if (heart) null else scene.orb(node)?.visualState(FireplaceVisual) as? Coal
        if (heart) {
            hearth.bed(0.0, 0.0, out)
        } else if (coal != null) {
            hearth.bed(coal.shownX, coal.shownY, out)
        }
        return heart || coal != null
    }

    private companion object {
        const val HAZE_UP = 0.3
        const val JITTER_SEED = 0xF1A3EL
        const val JITTER = 0.2

        const val SOLID = 215
        const val BODY_ALPHA = 0.8f
        const val PIT_SOLID_HEAT = 200f
        const val PIT_ALPHA = 0.3f
        const val FEATHER_ROWS = 9
        const val FEATHER_FLOOR = 0.12f
        const val BLOOM_RADIUS = 0.5f
        const val BLOOM_HEAT = 200
        const val BLOOM_ALPHA = 0.3f

        const val COAL_HEAT = 45.0
        const val COAL_HEAT_GLOW = 130.0
        const val ASH_RED = 0xFF2A0A04.toInt()
        const val ASH_GLOW = 0.3f
        const val CORE_SHARE = 0.55
        const val RIM_IDLE = 0.2
        const val NODE_TINT = 0.35f
        const val NODE_TINT_HEARD = 0.5f
        const val WHITE_FROM = 0.5
        const val NEAR_SCALE = 0.25
        const val NODE_RIM = 0.75
        const val NODE_RIM_DP = 1f
        const val CORE_FLICKER = 0.25
        const val CORE_DP = 9.0
        const val CORE_GLOW_DP = 3.0
        const val GLOW_FLOOR = 0.1
        const val GLOW_LIFT = 0.35
        const val GLOW_DP = 7.0
        const val GLOW_DP_LIFT = 8.0

        const val HEART_DP = 5.0
        const val HEART_BREATH_DP = 1.0
        const val HEART_RING = 1.9
        const val HEART_RING_DP = 1.5f
        const val HEART_RING_ALPHA = 0.7f

        const val SPARK_COOL = 90
        const val TINT_MAX = 0.4f
        const val TINT_REACH = 4
        const val SPARK_RISE = 1.15
        const val SPARK_DRIFT = 0.08
        const val SPARK_WAVES = 2.0
        const val SPARK_DP = 2.2f

        /** A cell's opacity: a smooth step over the fringe from [HeatGrid.VISIBLE] to [SOLID], then nearly opaque. */
        fun edge(h: Int): Float {
            val t = ((h - HeatGrid.VISIBLE).toDouble() / (SOLID - HeatGrid.VISIBLE)).coerceIn(0.0, 1.0)
            return smoothstep(t).toFloat() * BODY_ALPHA
        }

        /** The flames' foot fades in over [FEATHER_ROWS] rows from the bed, so it sinks into the coals. */
        fun feather(rowsUp: Int): Float {
            val t = (rowsUp / FEATHER_ROWS.toDouble()).coerceIn(0.0, 1.0)
            return FEATHER_FLOOR + (1 - FEATHER_FLOOR) * smoothstep(t).toFloat()
        }

        fun radiusOf(hearth: Hearth, glow: Double, scale: Double): Double =
            hearth.dp * (CORE_DP + CORE_GLOW_DP * glow) * scale
    }
}

private const val COVERAGE = 0.3
private const val MIN_SCALE = 0.2
private const val MAX_SCALE = 1.6
private const val BASE_RADIUS_DP = 9.0

/**
 * How big each of [count] coals is against its base size over a bed of [bedDp] square dp: they cover about
 * [COVERAGE] of it, so fewer coals are larger and a crowd is small, within [MIN_SCALE] and [MAX_SCALE].
 */
internal fun coalScale(count: Int, bedDp: Double): Double {
    if (count <= 0) return 1.0
    return sqrt(COVERAGE * bedDp / (count * PI * BASE_RADIUS_DP * BASE_RADIUS_DP)).coerceIn(MIN_SCALE, MAX_SCALE)
}
