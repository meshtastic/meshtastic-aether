package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.sqrt

private const val EDGE_ALPHA = 0.12

/** An edge touching a node that carries all the relayed traffic is this much wider; at a share of 0.7 about twice. */
private const val EDGE_RELAY_WIDENING = 1.5f
private const val PULSE_TAIL_ALPHA = 0.5f
private const val PULSE_HEAD_RADIUS = 0.012f
private const val PULSE_TAIL_WIDTH_DP = 2f

/** The gradient's bottom is this much further round the hue wheel than its top. */
private const val BOTTOM_HUE_OFFSET_DEG = 20.0

/**
 * Fills a [DisplayList] with one frame of the scene's look: the field, edges, the anchor, every orb's halo and core,
 * pulses and ripples. It places everything through a [ViewSpace], so the flat scene and every spatial view draw the
 * same frame. Holds every buffer a frame needs, so a steady frame allocates nothing.
 */
internal class AmbientEmitter(private val ambient: AmbientLook, private val instance: VisualInstance) {
    private val colors = SceneColors()
    private val look = OrbLook(ambient)
    private val a = Placed()
    private val b = Placed()
    private val tail = Placed()
    private val head = Placed()

    // This frame's light: the light's dim for the hour, the core's gentler share of it and the saturation.
    private var dim = 1f
    private var coreDim = 1f
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, tSeconds: Double, space: ViewSpace, out: DisplayList) {
        colors.use(light)
        dim = light.dim(scene.minuteOfDay).toFloat()
        coreDim = sqrt(dim)
        sat = ambient.saturation
        out.clear()
        // The haze leads the sprites so a renderer that draws in order keeps it behind the orbs.
        backdrop(scene, light, tSeconds, space, out)
        out.endGroup(ScenePasses.BACKGROUND)
        edges(scene, light, space, out)
        out.endGroup(ScenePasses.EDGES)
        anchor(scene, light, space, out)
        out.endGroup(ScenePasses.ANCHOR)
        orbs(scene, space, out)
        out.endGroup(ScenePasses.CORES, softPass = ScenePasses.HALOS, lowResSoft = true)
        pulses(scene, space, out)
        out.endGroup(ScenePasses.PULSES)
        ripples(scene, light, space, out)
        out.endGroup(ScenePasses.RIPPLES)
    }

    private fun backdrop(scene: SceneModel, light: SceneLight, tSeconds: Double, space: ViewSpace, out: DisplayList) {
        val hueDeg = timeHueOffset(scene.minuteOfDay) + ambient.hueShift
        val shade = dim * ambient.fieldBreath(tSeconds)
        out.top = shiftColor(light.backgroundTop, hueDeg, sat, shade)
        out.bottom = shiftColor(light.backgroundBottom, hueDeg + BOTTOM_HUE_OFFSET_DEG, sat, shade)
        out.sway = ambient.sway.toFloat()
        out.keepBlack = light.keepBlack
        if (scene.haze > MIN_HAZE) {
            val color = desaturate(light.haze, sat)
            val alpha = (scene.haze * HAZE_ALPHA * dim).toFloat()
            out.haze = withAlpha(color, alpha)
            space.haze(out, color, alpha * scene.handover.share(instance))
        }
    }

    private fun edges(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        for (e in scene.edges) {
            if (!draws(scene, e.a) || !space.resolve(scene, e.a, a) || !space.resolve(scene, e.b, b)) continue
            val alpha = (EDGE_ALPHA * scene.edgeStrength(e) * dim).toFloat()
            val rhythm = scene.params.rhythm
            val backbone = maxOf(rhythm.relayShare(e.a), rhythm.relayShare(e.b)).toFloat()
            val width = space.dp * ((a.scale + b.scale) / 2).toFloat() * (1f + EDGE_RELAY_WIDENING * backbone)
            out.line(a, b, light.edge, alpha, width)
        }
    }

    private fun anchor(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        if (!draws(scene, null)) return
        val ring = ambient.anchorBreath.toFloat()
        val color = desaturate(colors.anchor(scene, light), sat)
        space.anchor(
            scene,
            out,
            breathing = ANCHOR_RING_REST + ANCHOR_RING_BREATH * ring,
            argb = color,
            ringAlpha = anchorRingAlpha(ring) * coreDim,
            fillAlpha = anchorFillAlpha(ring) * coreDim,
        )
    }

    /** Every orb's halo and crisp core, in the space's draw order. */
    private fun orbs(scene: SceneModel, space: ViewSpace, out: DisplayList) {
        val unit = space.unit
        for (i in 0 until space.orbCount) {
            val o = space.orbAt(i)
            if (o == null || !scene.handover.draws(instance, o.node)) continue
            look.fill(scene, o, space.placeOrb(scene, o, a), colors, sat)
            val s = a.scale.toFloat()
            out.sprite(a, unit * look.haloRadius * s, look.haloColor, look.haloAlpha * dim, crisp = false)
            val core = maxOf(space.minCore, unit * look.coreGlowRadius) * look.coreScale * s
            out.sprite(a, core, look.color, look.coreAlpha * coreDim, crisp = true)
        }
    }

    private fun pulses(scene: SceneModel, space: ViewSpace, out: DisplayList) {
        for (pu in scene.pulses) {
            val placed = draws(scene, pu.fromNode) && space.resolve(scene, pu.fromNode, a) &&
                space.resolve(scene, pu.toNode, b)
            if (!placed) continue
            val p = scene.progress(pu).toFloat()
            val tp = (p - PULSE_TAIL).coerceAtLeast(0f)
            tail.lerp(a, b, tp.toDouble())
            head.lerp(a, b, p.toDouble())
            val s = head.scale.toFloat()
            val color = desaturate(colors.node(pu.colorNode), sat)
            val alpha = (if (p >= 1f) ARRIVED_PULSE_ALPHA else PULSE_ALPHA) * dim
            out.line(tail, head, color, alpha * PULSE_TAIL_ALPHA, PULSE_TAIL_WIDTH_DP * space.dp * s)
            out.sprite(head, space.unit * PULSE_HEAD_RADIUS * s, color, alpha, crisp = true)
        }
    }

    private fun ripples(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        for (rp in scene.ripples) {
            val o = scene.orb(rp.node)
            if (o == null || !scene.handover.draws(instance, rp.node)) continue
            space.placeOrb(scene, o, a)
            val s = a.scale.toFloat()
            val p = scene.progress(rp).toFloat()
            val fade = (1f - p) * (1f - p) * (if (rp.echo == 0) RIPPLE_ALPHA else ECHO_RIPPLE_ALPHA) * dim
            val reach = space.unit * (RIPPLE_REACH + RIPPLE_REACH_PER_STRENGTH * rp.strength) * s
            val hue = RippleLook.hueDegrees(rp)
            val base = if (rp.kind == PacketKind.Other) light.text else colors.shifted(rp.node, hue)
            val color = cool(desaturate(base, sat), RippleLook.coolMix(rp))
            val widthDp = RippleLook.rippleWidthDp(rp.kind, RippleLook.widthTrim(rp), p.toDouble())
            val width = widthDp.toFloat() * space.dp * s
            val dashes = if (RippleLook.style(rp) == RingStyle.Dashed) RippleLook.DASH_COUNT else 0
            out.ring(a, reach * scene.spread(rp).toFloat(), width, color, fade, dashes)
        }
    }

    /** Whether this visual draws [node] (null is the anchor) this frame; see [VisualHandover.draws]. */
    private fun draws(scene: SceneModel, node: Long?): Boolean =
        scene.handover.draws(instance, node ?: scene.anchor?.node ?: ANCHORLESS)

    private companion object {
        /** Stands for the anchor before our own node is known. */
        const val ANCHORLESS = 0L
    }
}
