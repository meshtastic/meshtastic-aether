package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.sin

/**
 * Fills a [DisplayList] with the sky through a [Sky]: the backdrop, the links, the anchor, the stars, the pulses
 * travelling between them and the rings from packets heard. Draws only what [SceneModel.handover] gives [instance], so
 * a switch hands each node over at its own moment, and allocates nothing on a steady frame.
 */
internal class StarEmitter(private val instance: ConstellationInstance) {
    private val colors = SceneColors()
    private val a = Placed()
    private val b = Placed()
    private val tail = Placed()
    private val at = Placed()
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, sky: Sky, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        val atmo = instance.atmosphere
        atmo.emitBackdrop(light, dim, sat, out)
        sky.haze(scene, light, dim, sat, instance, atmo, out)
        out.endGroup(ScenePasses.BACKGROUND)
        edges(scene, light, sky, atmo, dim, out)
        anchor(scene, light, sky, atmo, dim, out)
        stars(scene, sky, dim, out)
        pulses(scene, sky, dim, out)
        rings(scene, light, sky, dim, out)
    }

    @Suppress("LongParameterList")
    private fun edges(
        scene: SceneModel,
        light: SceneLight,
        sky: Sky,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        val edgeColor = desaturate(light.edge, sat)
        val gravityScale = (EDGE_GRAVITY_BASE + EDGE_GRAVITY_SPAN * atmo.gravity).toFloat()
        for (e in scene.edges) {
            val alpha = (scene.edgeStrength(e) * e.weight).toFloat() * EDGE_ALPHA * gravityScale * dim
            val drawn = alpha > 0f && scene.handover.draws(instance, e.a)
            if (drawn && place(scene, sky, e.a, a) && place(scene, sky, e.b, b)) {
                out.line(a, b, edgeColor, alpha, sky.dp * EDGE_WIDTH_DP)
            }
        }
        out.endGroup(ScenePasses.EDGES)
    }

    @Suppress("LongParameterList")
    private fun anchor(
        scene: SceneModel,
        light: SceneLight,
        sky: Sky,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        if (scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) {
            sky.anchor(at)
            val breath = atmo.anchorBreath.toFloat()
            val color = desaturate(colors.anchor(scene, light), sat)
            val radius = sky.unit * ANCHOR_RADIUS * (ANCHOR_RING_REST + ANCHOR_RING_BREATH * breath)
            val alpha = (ANCHOR_ALPHA_REST + ANCHOR_ALPHA_BREATH * breath) * dim
            out.ring(at, radius, sky.dp, color, alpha, dashes = 0)
        }
        out.endGroup(ScenePasses.ANCHOR)
    }

    private fun stars(scene: SceneModel, sky: Sky, dim: Float, out: DisplayList) {
        for (o in scene.orbs) {
            val star = o.visualState(ConstellationVisual) as? Star
            if (star != null && scene.handover.draws(instance, o.node)) star(scene, o, star, sky, dim, out)
        }
        out.endGroup(ScenePasses.CORES, softPass = ScenePasses.HALOS, lowResSoft = true)
    }

    /** One star: a soft halo that grows when its node is heard, and a crisp core that twinkles. */
    @Suppress("LongParameterList")
    private fun star(scene: SceneModel, o: Orb, star: Star, sky: Sky, dim: Float, out: DisplayList) {
        sky.place(star.shownX, star.shownY, at)
        val st = star.style
        st.refresh(o)
        val color = desaturate(colors.node(o.node), sat)
        val haloColor = if (st.haloHueDegrees == 0) {
            color
        } else {
            desaturate(colors.shifted(o.node, st.haloHueDegrees), sat)
        }
        val g = (scene.glow(o).toFloat() + FLARE_GLOW_SHARE * star.flare.toFloat()).coerceAtMost(1f)
        val lift = (st.brightness * st.flicker).toFloat()
        val twinkle = TWINKLE_REST + TWINKLE_DEPTH * sin(instance.seconds * star.rate + star.phase).toFloat()
        val halo = sky.unit * (HALO_REST + HALO_GROWTH * g) * st.haloScale.toFloat()
        out.sprite(at, halo, haloColor, (HALO_ALPHA * g * g * lift * dim).coerceIn(0f, 1f), crisp = false)
        val core = maxOf(sky.minCore, sky.unit * CORE_RADIUS * (1 + g) * st.coreSize.toFloat())
        val coreAlpha = ((CORE_REST + (1 - CORE_REST) * g) * twinkle * st.coreAlpha.toFloat() * lift * dim)
            .coerceIn(0f, 1f)
        out.sprite(at, core, color, coreAlpha, true)
    }

    private fun pulses(scene: SceneModel, sky: Sky, dim: Float, out: DisplayList) {
        for (p in scene.pulses) {
            val ends = scene.handover.draws(instance, p.fromNode) &&
                place(scene, sky, p.fromNode, a) &&
                place(scene, sky, p.toNode, b)
            if (ends) pulse(scene, p, sky, dim, out)
        }
        out.endGroup(ScenePasses.PULSES)
    }

    /** A pulse between its two placed ends [a] and [b]: a bright point with a faint tail, fading as it lands. */
    private fun pulse(scene: SceneModel, p: Pulse, sky: Sky, dim: Float, out: DisplayList) {
        val t = scene.progress(p)
        val tp = (t - PULSE_TAIL).coerceAtLeast(0.0)
        tail.lerp(a, b, tp)
        at.lerp(a, b, t)
        val fade = (1 - t).toFloat()
        val color = desaturate(colors.node(p.colorNode), sat)
        val alpha = PULSE_ALPHA * p.strength * fade * dim
        out.line(tail, at, color, alpha * PULSE_TAIL_ALPHA, sky.dp * PULSE_TAIL_WIDTH_DP)
        out.sprite(at, sky.unit * PULSE_RADIUS, color, alpha, crisp = true)
    }

    private fun rings(scene: SceneModel, light: SceneLight, sky: Sky, dim: Float, out: DisplayList) {
        for (r in scene.ripples) {
            val star = scene.orb(r.node)?.visualState(ConstellationVisual) as? Star
            if (star != null && scene.handover.draws(instance, r.node)) ring(scene, light, r, star, sky, dim, out)
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    /**
     * A thin ring out from [star] for a packet heard, wider (unless motion is reduced) and fainter as it ages; echoes
     * are fainter still.
     */
    @Suppress("LongParameterList")
    private fun ring(
        scene: SceneModel,
        light: SceneLight,
        r: Ripple,
        star: Star,
        sky: Sky,
        dim: Float,
        out: DisplayList,
    ) {
        val t = scene.progress(r).toFloat()
        val fade = (1 - t) * (1 - t)
        val alpha = RING_ALPHA * r.strength * fade * dim / (1 + r.echo)
        if (alpha <= 0f) return
        sky.place(star.shownX, star.shownY, at)
        val radius = sky.unit * (RING_START + RING_GROWTH * scene.spread(r).toFloat())
        val hue = RippleLook.hueDegrees(r)
        val base = if (r.kind == PacketKind.Other) light.text else colors.shifted(r.node, hue)
        val color = cool(desaturate(base, sat), RippleLook.coolMix(r))
        val widthDp = (RippleLook.rippleWidthDp(r.kind, RippleLook.widthTrim(r), t.toDouble()) * RING_WIDTH_SCALE)
            .toFloat()
        val dashes = if (RippleLook.style(r) == RingStyle.Dashed) RippleLook.DASH_COUNT else 0
        out.ring(at, radius, sky.dp * widthDp, color, alpha, dashes)
    }

    /** Places [node]'s star (null or our own node is the anchor) into [out]; false when it has no star yet. */
    private fun place(scene: SceneModel, sky: Sky, node: Long?, out: Placed): Boolean {
        val star = if (node == null || node == scene.anchor?.node) {
            null
        } else {
            scene.orb(node)?.visualState(ConstellationVisual) as? Star ?: return false
        }
        if (star == null) sky.anchor(out) else sky.place(star.shownX, star.shownY, out)
        return true
    }

    private companion object {
        const val ANCHORLESS = 0L
        const val EDGE_ALPHA = 0.12f
        const val EDGE_WIDTH_DP = 0.75f
        const val EDGE_GRAVITY_BASE = 0.7
        const val EDGE_GRAVITY_SPAN = 0.6
        const val ANCHOR_RADIUS = 0.018f
        const val ANCHOR_RING_REST = 0.9f
        const val ANCHOR_RING_BREATH = 0.2f
        const val ANCHOR_ALPHA_REST = 0.38f
        const val ANCHOR_ALPHA_BREATH = 0.24f
        const val TWINKLE_REST = 0.85f
        const val TWINKLE_DEPTH = 0.15f
        const val HALO_REST = 0.012f
        const val HALO_GROWTH = 0.05f
        const val HALO_ALPHA = 0.35f
        const val FLARE_GLOW_SHARE = 0.35f
        const val CORE_RADIUS = 0.0035f
        const val CORE_REST = 0.45f
        const val PULSE_RADIUS = 0.004f
        const val PULSE_ALPHA = 0.9f
        const val PULSE_TAIL = 0.14
        const val PULSE_TAIL_ALPHA = 0.45f
        const val PULSE_TAIL_WIDTH_DP = 1.2f
        const val RING_START = 0.008f
        const val RING_GROWTH = 0.1f
        const val RING_ALPHA = 0.55f
        const val RING_WIDTH_SCALE = 0.65
    }
}
