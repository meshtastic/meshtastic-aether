package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.sin

/**
 * Fills a [DisplayList] with the strands through a [Loom]: the backdrop, one line and one bead for each node, our own
 * node's ring and a thin ring out from a bead when its node is heard. Draws only what [SceneModel.handover] gives
 * [instance], so a switch hands each node over at its own moment, and allocates nothing on a steady frame.
 */
internal class StrandsEmitter(private val instance: StrandsInstance) {
    private val colors = SceneColors()
    private val top = Placed()
    private val bead = Placed()
    private var beadX = FloatArray(INITIAL_BEADS)
    private var beadY = FloatArray(INITIAL_BEADS)
    private var beadZ = FloatArray(INITIAL_BEADS)
    private var beadGlow = FloatArray(INITIAL_BEADS)
    private var beadColor = IntArray(INITIAL_BEADS)
    private var beadScale = FloatArray(INITIAL_BEADS)
    private var beadLift = FloatArray(INITIAL_BEADS)
    private var beadCount = 0
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, loom: Loom, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        val atmo = instance.atmosphere
        atmo.emitBackdrop(light, dim, sat, out)
        loom.haze(scene, light, dim, sat, instance, atmo, out)
        out.endGroup(ScenePasses.BACKGROUND)
        val lift = sin(2 * PI * instance.seconds / ARC_BREATH_SECONDS)
        strands(scene, loom, atmo, lift, dim, out)
        beads(loom, dim, out)
        anchor(scene, light, loom, atmo, dim, out)
        rings(scene, light, loom, atmo, lift, dim, out)
    }

    @Suppress("LongParameterList")
    private fun strands(
        scene: SceneModel,
        loom: Loom,
        atmo: VisualAtmosphere,
        lift: Double,
        dim: Float,
        out: DisplayList,
    ) {
        beadCount = 0
        val width = loom.dp * STRAND_WIDTH_DP
        for (o in scene.orbs) {
            val strand = o.visualState(StrandsVisual) as? Strand
            if (strand == null || !scene.handover.draws(instance, o.node)) continue
            val swing = strand.swing(instance.seconds, instance.breezePhase, atmo.gravity, atmo.wobble)
            loom.hang(strand, swing, lift, top, bead)
            val st = strand.style
            st.refresh(o)
            val g = scene.glow(o).toFloat()
            val liftBright = (st.brightness * st.flicker).toFloat()
            val color = desaturate(colors.node(o.node), sat)
            val strandColor = if (st.haloHueDegrees == 0) {
                color
            } else {
                desaturate(colors.shifted(o.node, st.haloHueDegrees), sat)
            }
            val strandAlpha = ((STRAND_REST + STRAND_GLOW * g) * liftBright * dim).coerceIn(0f, 1f)
            out.line(top, bead, strandColor, strandAlpha, width * (1f + STRAND_WIDTH_GLOW * g))
            saveBead(
                bead.x.toFloat(),
                bead.y.toFloat(),
                bead.z.toFloat(),
                g,
                color,
                st.coreSize.toFloat(),
                (st.coreAlpha * liftBright).toFloat(),
            )
        }
        out.endGroup(ScenePasses.EDGES)
    }

    @Suppress("LongParameterList")
    private fun saveBead(x: Float, y: Float, z: Float, glow: Float, color: Int, scale: Float, lift: Float) {
        if (beadCount == beadX.size) {
            val next = beadX.size * 2
            beadX = beadX.copyOf(next)
            beadY = beadY.copyOf(next)
            beadZ = beadZ.copyOf(next)
            beadGlow = beadGlow.copyOf(next)
            beadColor = beadColor.copyOf(next)
            beadScale = beadScale.copyOf(next)
            beadLift = beadLift.copyOf(next)
        }
        beadX[beadCount] = x
        beadY[beadCount] = y
        beadZ[beadCount] = z
        beadGlow[beadCount] = glow
        beadColor[beadCount] = color
        beadScale[beadCount] = scale
        beadLift[beadCount] = lift
        beadCount++
    }

    private fun beads(loom: Loom, dim: Float, out: DisplayList) {
        for (i in 0 until beadCount) {
            val g = beadGlow[i]
            val radius = maxOf(loom.minBead, loom.unit * (BEAD_RADIUS + BEAD_GROWTH * g) * beadScale[i])
            val alpha = ((BEAD_REST + (1 - BEAD_REST) * g) * beadLift[i] * dim).coerceIn(0f, 1f)
            out.sprite(beadX[i], beadY[i], beadZ[i], radius, beadColor[i], alpha, crisp = true)
        }
        out.endGroup(ScenePasses.CORES)
    }

    @Suppress("LongParameterList")
    private fun anchor(
        scene: SceneModel,
        light: SceneLight,
        loom: Loom,
        atmo: VisualAtmosphere,
        dim: Float,
        out: DisplayList,
    ) {
        if (scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) {
            loom.anchor(bead)
            val breath = atmo.anchorBreath.toFloat()
            val color = desaturate(colors.anchor(scene, light), sat)
            val radius = loom.unit * ANCHOR_RADIUS * (ANCHOR_RING_REST + ANCHOR_RING_BREATH * breath)
            val alpha = (ANCHOR_ALPHA_REST + ANCHOR_ALPHA_BREATH * breath) * dim
            out.ring(bead, radius, loom.dp, color, alpha, dashes = 0)
        }
        out.endGroup(ScenePasses.ANCHOR)
    }

    /** A thin ring out from a bead for a packet heard, wider (unless motion is reduced) and fainter as it ages. */
    @Suppress("LongParameterList")
    private fun rings(
        scene: SceneModel,
        light: SceneLight,
        loom: Loom,
        atmo: VisualAtmosphere,
        lift: Double,
        dim: Float,
        out: DisplayList,
    ) {
        for (r in scene.ripples) {
            val t = scene.progress(r).toFloat()
            val alpha = RING_ALPHA * r.strength * (1 - t) * (1 - t) * dim / (1 + r.echo)
            val strand = if (alpha > 0f) drawn(scene, r.node) else null
            if (strand == null) continue
            val swing = strand.swing(instance.seconds, instance.breezePhase, atmo.gravity, atmo.wobble)
            loom.hang(strand, swing, lift, top, bead)
            val radius = loom.unit * (RING_START + RING_GROWTH * scene.spread(r).toFloat())
            val hue = RippleLook.hueDegrees(r)
            val base = if (r.kind == PacketKind.Other) light.text else colors.shifted(r.node, hue)
            val color = cool(desaturate(base, sat), RippleLook.coolMix(r))
            val rawWidth = RippleLook.rippleWidthDp(r.kind, RippleLook.widthTrim(r), t.toDouble())
            val widthDp = (rawWidth * RING_WIDTH_SCALE).toFloat()
            val dashes = if (RippleLook.style(r) == RingStyle.Dashed) RippleLook.DASH_COUNT else 0
            out.ring(bead, radius, loom.dp * widthDp, color, alpha, dashes)
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    /** [node]'s strand when it has one and the handover gives it to [instance] this frame, else null. */
    private fun drawn(scene: SceneModel, node: Long): Strand? {
        val strand = scene.orb(node)?.visualState(StrandsVisual) as? Strand
        return if (strand != null && scene.handover.draws(instance, node)) strand else null
    }

    private companion object {
        const val INITIAL_BEADS = 64
        const val ANCHORLESS = 0L

        /** The arc the strands hang from rises and falls once in this many seconds. */
        const val ARC_BREATH_SECONDS = 71.0
        const val STRAND_WIDTH_DP = 0.9f
        const val STRAND_WIDTH_GLOW = 0.45f
        const val STRAND_REST = 0.16f
        const val STRAND_GLOW = 0.4f
        const val BEAD_RADIUS = 0.004f
        const val BEAD_GROWTH = 0.006f
        const val BEAD_REST = 0.4f
        const val ANCHOR_RADIUS = 0.018f
        const val ANCHOR_RING_REST = 0.9f
        const val ANCHOR_RING_BREATH = 0.2f
        const val ANCHOR_ALPHA_REST = 0.38f
        const val ANCHOR_ALPHA_BREATH = 0.24f
        const val RING_START = 0.008f
        const val RING_GROWTH = 0.08f
        const val RING_ALPHA = 0.55f
        const val RING_WIDTH_SCALE = 0.65
    }
}
