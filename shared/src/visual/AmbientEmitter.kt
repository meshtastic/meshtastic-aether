package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.sqrt

private const val EDGE_ALPHA = 0.12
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
internal class AmbientEmitter {
    private val colors = SceneColors()
    private val look = OrbLook()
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
        sat = scene.look.saturation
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
        val hueDeg = timeHueOffset(scene.minuteOfDay) + scene.look.hueShift
        val shade = dim * scene.fieldBreath(tSeconds)
        out.top = shiftColor(Color(light.backgroundTop), hueDeg, sat, shade).toArgb()
        out.bottom = shiftColor(Color(light.backgroundBottom), hueDeg + BOTTOM_HUE_OFFSET_DEG, sat, shade).toArgb()
        out.sway = scene.look.sway.toFloat()
        out.keepBlack = light.keepBlack
        if (scene.haze > MIN_HAZE) {
            val color = desaturate(Color(light.haze), sat)
            val alpha = (scene.haze * HAZE_ALPHA * dim).toFloat()
            out.haze = color.copy(alpha = alpha).toArgb()
            space.haze(out, color.toArgb(), alpha)
        }
    }

    private fun edges(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        for (e in scene.edges) {
            if (!space.resolve(scene, e.a, a) || !space.resolve(scene, e.b, b)) continue
            val alpha = (EDGE_ALPHA * scene.edgeStrength(e) * dim).toFloat()
            out.line(a, b, light.edge, alpha, space.dp * ((a.scale + b.scale) / 2).toFloat())
        }
    }

    private fun anchor(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        val ring = scene.look.anchorBreath.toFloat()
        val color = desaturate(scene.anchor?.let { colors.node(it.node) } ?: Color(light.anchor), sat)
        space.anchor(
            scene,
            out,
            breathing = ANCHOR_RING_REST + ANCHOR_RING_BREATH * ring,
            argb = color.toArgb(),
            ringAlpha = anchorRingAlpha(ring) * coreDim,
            fillAlpha = anchorFillAlpha(ring) * coreDim,
        )
    }

    /** Every orb's halo and crisp core, in the space's draw order. */
    private fun orbs(scene: SceneModel, space: ViewSpace, out: DisplayList) {
        val unit = space.unit
        for (i in 0 until space.orbCount) {
            val o = space.orbAt(i) ?: continue
            look.fill(scene, o, space.placeOrb(scene, o, a), colors, sat)
            val s = a.scale.toFloat()
            out.sprite(a, unit * look.haloRadius * s, look.haloColor.toArgb(), look.haloAlpha * dim, crisp = false)
            val core = maxOf(space.minCore, unit * look.coreGlowRadius) * look.coreScale * s
            out.sprite(a, core, look.color.toArgb(), look.coreAlpha * coreDim, crisp = true)
        }
    }

    private fun pulses(scene: SceneModel, space: ViewSpace, out: DisplayList) {
        for (pu in scene.pulses) {
            if (!space.resolve(scene, pu.fromNode, a) || !space.resolve(scene, pu.toNode, b)) continue
            val p = scene.progress(pu).toFloat()
            val tp = (p - PULSE_TAIL).coerceAtLeast(0f)
            tail.lerp(a, b, tp.toDouble())
            head.lerp(a, b, p.toDouble())
            val s = head.scale.toFloat()
            val color = desaturate(colors.node(pu.colorNode), sat).toArgb()
            val alpha = (if (p >= 1f) ARRIVED_PULSE_ALPHA else PULSE_ALPHA) * dim
            out.line(tail, head, color, alpha * PULSE_TAIL_ALPHA, PULSE_TAIL_WIDTH_DP * space.dp * s)
            out.sprite(head, space.unit * PULSE_HEAD_RADIUS * s, color, alpha, crisp = true)
        }
    }

    private fun ripples(scene: SceneModel, light: SceneLight, space: ViewSpace, out: DisplayList) {
        for (rp in scene.ripples) {
            val o = scene.orb(rp.node) ?: continue
            space.placeOrb(scene, o, a)
            val s = a.scale.toFloat()
            val p = scene.progress(rp).toFloat()
            val fade = (1f - p) * (1f - p) * (if (rp.echo == 0) RIPPLE_ALPHA else ECHO_RIPPLE_ALPHA) * dim
            val reach = space.unit * (RIPPLE_REACH + RIPPLE_REACH_PER_STRENGTH * rp.strength) * s
            val hue = RippleLook.hueDegrees(rp)
            val base = if (rp.kind == PacketKind.Other) Color(light.text) else colors.shifted(rp.node, hue)
            val color = cool(desaturate(base, sat), RippleLook.coolMix(rp)).toArgb()
            val widthDp = RippleLook.rippleWidthDp(rp.kind, RippleLook.widthTrim(rp), p.toDouble())
            val width = widthDp.toFloat() * space.dp * s
            val dashes = if (RippleLook.style(rp) == RingStyle.Dashed) DASH_COUNT else 0
            out.ring(a, reach * p, width, color, fade, dashes)
        }
    }
}
