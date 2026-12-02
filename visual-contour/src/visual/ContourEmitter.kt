package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * Fills a [DisplayList] with the map through a [Ground]: the contour lines, the pulses travelling between nodes, each
 * node's mark, the rings from packets heard and the anchor. Links are not drawn standing: the pulses that travel them
 * show them, so the map stays a map. Draws only the nodes [SceneModel.handover] gives [instance], fades the lines by
 * its share, and allocates nothing on a steady frame.
 */
internal class ContourEmitter(private val instance: ContourInstance) {
    private val colors = SceneColors()
    private val a = Placed()
    private val b = Placed()
    private val at = Placed()

    private val tracer = ContourTracer()
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, ground: Ground, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        val atmo = instance.atmosphere
        atmo.emitBackdrop(light, dim, sat, out)
        contours(scene, ground, atmo, dim, out)
        pulses(scene, ground, dim, out)
        marks(scene, ground, dim, out)
        rings(scene, light, ground, dim, out)
        anchor(scene, light, ground, atmo, dim, out)
    }

    private fun contours(
        scene: SceneModel,
        ground: Ground,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        val field = instance.field
        val share = scene.handover.share(instance)
        if (field.reported && field.high - field.low >= AltitudeField.FLAT_METERS && share > 0f) {
            val whole = floor(field.drift)
            val creep = field.drift - whole
            val hueShift = atmo.hueShift * TERRAIN_HUE_SHARE
            val alphaBoost = ALPHA_GRAVITY_BASE + ALPHA_GRAVITY_SPAN * atmo.gravity + ALPHA_PAD_SPAN * atmo.padLevel
            val alphaScale = alphaBoost.toFloat()
            for (k in 0 until LEVELS) {
                val h = (k + creep) / LEVELS
                val fade = sin(PI * h).toFloat()
                val index = mod(k - whole.toLong(), INDEX_EVERY) == 0L
                val alpha = ((if (index) INDEX_ALPHA else LINE_ALPHA) * fade * alphaScale * dim * share)
                    .coerceIn(0f, 1f)
                val width = ground.dp * if (index) INDEX_WIDTH_DP else LINE_WIDTH_DP
                val altitude = field.low + h * (field.high - field.low)
                if (alpha > 0f) {
                    val color = desaturate(shiftColor(terrain(h, index), hueShift, 1.0, 1.0), sat)
                    tracer.trace(field, ground, altitude, h, color, alpha, width, out)
                }
            }
        }
        out.endGroup(ScenePasses.EDGES)
    }

    private fun pulses(scene: SceneModel, ground: Ground, dim: Float, out: DisplayList) {
        for (p in scene.pulses) {
            val alpha = PULSE_ALPHA * p.strength * (1 - scene.progress(p)).toFloat() * dim
            val drawn = alpha > 0f && scene.handover.draws(instance, p.fromNode)
            if (drawn && ends(scene, ground, p.fromNode, p.toNode)) {
                val t = scene.progress(p)
                at.lerp(a, b, t)
                b.lerp(a, b, (t - PULSE_TAIL).coerceAtLeast(0.0))
                out.line(b, at, desaturate(colors.node(p.colorNode), sat), alpha, ground.dp * PULSE_WIDTH_DP)
            }
        }
        out.endGroup(ScenePasses.PULSES)
    }

    /** Each node's mark: a small ring on the flat map, a short stake on the terrain in space, brighter when heard. */
    private fun marks(scene: SceneModel, ground: Ground, dim: Float, out: DisplayList) {
        for (o in scene.orbs) {
            val mark = o.visualState(ContourVisual) as? Mark
            if (mark == null || !scene.handover.draws(instance, o.node)) continue
            val st = mark.style
            st.refresh(o)
            val pulse = mark.pulse.toFloat()
            val g = (scene.glow(o).toFloat() + PULSE_GLOW_SHARE * pulse).coerceAtMost(1f)
            val h = instance.field.height(instance.field.at(mark.shownX, mark.shownY))
            val tint = desaturate(colors.node(o.node), sat)
            val lift = (st.brightness * st.flicker).toFloat()
            val alpha = ((MARK_REST + (1 - MARK_REST) * g) * st.coreAlpha.toFloat() * lift * dim).coerceIn(0f, 1f)
            ground.place(mark.shownX, mark.shownY, h, a)
            val stake = ground.stake(g) * st.coreSize.toFloat()
            if (stake > 0f) {
                b.x = a.x
                b.y = a.y + stake
                b.z = a.z
                out.line(a, b, tint, alpha, ground.dp * MARK_WIDTH_DP)
            } else {
                val radius = ground.dp * (MARK_DP + MARK_GROWTH_DP * g) * st.coreSize.toFloat()
                val stroke = ground.dp * (1f + PULSE_WIDTH_BOOST * pulse)
                out.ring(a, radius, stroke, tint, alpha, dashes = 0)
            }
        }
        out.endGroup(ScenePasses.CORES)
    }

    /** A thin ring out from a node for a packet heard, wider (unless motion is reduced) and fainter as it ages. */
    private fun rings(scene: SceneModel, light: SceneLight, ground: Ground, dim: Float, out: DisplayList) {
        for (r in scene.ripples) {
            val t = scene.progress(r).toFloat()
            val spread = scene.spread(r).toFloat()
            val alpha = RING_ALPHA * r.strength * (1 - t) * (1 - t) * dim / (1 + r.echo)
            val drawn = alpha > 0f && scene.handover.draws(instance, r.node)
            if (drawn && place(scene, ground, r.node, 1f, at)) {
                val radius = ground.unit * (RING_START + RING_GROWTH * spread)
                val hue = RippleLook.hueDegrees(r)
                val base = if (r.kind == PacketKind.Other) light.text else colors.shifted(r.node, hue)
                val color = cool(desaturate(base, sat), RippleLook.coolMix(r))
                val rawWidth = RippleLook.rippleWidthDp(r.kind, RippleLook.widthTrim(r), t.toDouble())
                val widthDp = (rawWidth * RING_WIDTH_SCALE).toFloat()
                val dashes = if (RippleLook.style(r) == RingStyle.Dashed) RippleLook.DASH_COUNT else 0
                out.ring(at, radius, ground.dp * widthDp, color, alpha, dashes)
            }
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    @Suppress("LongParameterList")
    private fun anchor(
        scene: SceneModel,
        light: SceneLight,
        ground: Ground,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        if (scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) {
            ground.anchor(at)
            val breath = atmo.anchorBreath.toFloat()
            val color = desaturate(colors.anchor(scene, light), sat)
            val radius = ground.unit * ANCHOR_RADIUS * (ANCHOR_RING_REST + ANCHOR_RING_BREATH * breath)
            val alpha = (ANCHOR_ALPHA_REST + ANCHOR_ALPHA_BREATH * breath) * dim
            out.ring(at, radius, ground.dp, color, alpha, dashes = 0)
        }
        out.endGroup(ScenePasses.ANCHOR)
    }

    /**
     * Places the ends of a line from [from] to [to] on the terrain into [a] and [b]; an end at the anchor goes where
     * [Ground.anchorToward] puts it. False when either node has no mark yet.
     */
    private fun ends(scene: SceneModel, ground: Ground, from: Long?, to: Long?): Boolean {
        val placed = place(scene, ground, from, 0f, a) && place(scene, ground, to, 0f, b)
        if (placed && isAnchor(scene, from)) ground.anchorToward(b, a)
        if (placed && isAnchor(scene, to)) ground.anchorToward(a, b)
        return placed
    }

    private fun isAnchor(scene: SceneModel, node: Long?) = node == null || node == scene.anchor?.node

    /**
     * Places [node] (null or our own node is the anchor) on the terrain into [out], [top] of the way up its stake;
     * false when it has no mark yet.
     */
    private fun place(scene: SceneModel, ground: Ground, node: Long?, top: Float, out: Placed): Boolean {
        val mark = if (node == null || isAnchor(scene, node)) null else scene.orb(node)?.visualState(ContourVisual)
        when {
            node == null || isAnchor(scene, node) -> ground.anchor(out)
            mark is Mark -> {
                val h = instance.field.height(instance.field.at(mark.shownX, mark.shownY))
                ground.place(mark.shownX, mark.shownY, h, out)
                out.y += ground.stake(0f) * top
            }
            else -> return false
        }
        return true
    }

    private companion object {
        const val ANCHORLESS = 0L

        /** Lines across the range at once, and every fourth one an index line, brighter and wider. */
        const val LEVELS = 10
        const val INDEX_EVERY = 4
        const val LINE_ALPHA = 0.4f
        const val INDEX_ALPHA = 0.7f
        const val LINE_WIDTH_DP = 0.8f
        const val INDEX_WIDTH_DP = 1.4f
        const val TERRAIN_HUE_SHARE = 0.25
        const val ALPHA_GRAVITY_BASE = 0.85
        const val ALPHA_GRAVITY_SPAN = 0.30
        const val ALPHA_PAD_SPAN = 0.12

        const val PULSE_ALPHA = 0.9f
        const val PULSE_TAIL = 0.12
        const val PULSE_WIDTH_DP = 1.5f
        const val MARK_REST = 0.4f
        const val MARK_DP = 2.5f
        const val MARK_GROWTH_DP = 3f
        const val MARK_WIDTH_DP = 1.2f
        const val PULSE_GLOW_SHARE = 0.35f
        const val PULSE_WIDTH_BOOST = 0.6f
        const val RING_START = 0.008f
        const val RING_GROWTH = 0.1f
        const val RING_ALPHA = 0.55f
        const val RING_WIDTH_SCALE = 0.65
        const val ANCHOR_RADIUS = 0.018f
        const val ANCHOR_RING_REST = 0.9f
        const val ANCHOR_RING_BREATH = 0.2f
        const val ANCHOR_ALPHA_REST = 0.38f
        const val ANCHOR_ALPHA_BREATH = 0.24f
    }
}

private fun mod(a: Long, m: Int): Long = ((a % m) + m) % m

private const val DEEP = 0xFF2E8FA6.toInt()
private const val GREEN = 0xFF67EA94.toInt()
private const val SAND = 0xFFF2CF8A.toInt()
private const val INDEX_LIFT = 0.25f
private const val WHITE = 0xFFFFFFFF.toInt()
private const val HALF_RANGE = 0.5

/**
 * The color of the terrain at [h] 0..1 of its range: a deep teal low down, Meshtastic green in the middle and warm sand
 * on the heights; an [index] line is lifted toward white.
 */
internal fun terrain(h: Double, index: Boolean = false): Int {
    val base = if (h < HALF_RANGE) {
        DisplayList.mix(DEEP, GREEN, (h / HALF_RANGE).toFloat())
    } else {
        DisplayList.mix(GREEN, SAND, ((h - HALF_RANGE) / HALF_RANGE).toFloat())
    }
    return if (index) DisplayList.mix(base, WHITE, INDEX_LIFT) else base
}
