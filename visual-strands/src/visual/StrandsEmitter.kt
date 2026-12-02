package org.meshtastic.aether.visual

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
    private var beadCount = 0
    private var sat = 1.0

    fun emit(scene: SceneModel, light: SceneLight, loom: Loom, out: DisplayList) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        sat = scene.saturation
        out.top = DisplayList.mix(DisplayList.BLACK, light.backgroundTop, dim)
        out.bottom = DisplayList.mix(DisplayList.BLACK, light.backgroundBottom, dim)
        out.keepBlack = light.keepBlack
        val lift = sin(2 * PI * instance.seconds / ARC_BREATH_SECONDS)
        strands(scene, loom, lift, dim, out)
        beads(loom, dim, out)
        anchor(scene, light, loom, dim, out)
        rings(scene, loom, lift, dim, out)
    }

    private fun strands(scene: SceneModel, loom: Loom, lift: Double, dim: Float, out: DisplayList) {
        beadCount = 0
        val width = loom.dp * STRAND_WIDTH_DP
        for (o in scene.orbs) {
            val strand = o.visualState(StrandsVisual) as? Strand
            if (strand == null || !scene.handover.draws(instance, o.node)) continue
            loom.hang(strand, strand.swing(instance.seconds), lift, top, bead)
            val g = scene.glow(o).toFloat()
            val color = desaturate(colors.node(o.node), sat)
            out.line(top, bead, color, (STRAND_REST + STRAND_GLOW * g) * dim, width)
            saveBead(bead.x.toFloat(), bead.y.toFloat(), bead.z.toFloat(), g, color)
        }
        out.endGroup(ScenePasses.EDGES)
    }

    private fun saveBead(x: Float, y: Float, z: Float, glow: Float, color: Int) {
        if (beadCount == beadX.size) {
            val next = beadX.size * 2
            beadX = beadX.copyOf(next)
            beadY = beadY.copyOf(next)
            beadZ = beadZ.copyOf(next)
            beadGlow = beadGlow.copyOf(next)
            beadColor = beadColor.copyOf(next)
        }
        beadX[beadCount] = x
        beadY[beadCount] = y
        beadZ[beadCount] = z
        beadGlow[beadCount] = glow
        beadColor[beadCount] = color
        beadCount++
    }

    private fun beads(loom: Loom, dim: Float, out: DisplayList) {
        for (i in 0 until beadCount) {
            val g = beadGlow[i]
            val radius = maxOf(loom.minBead, loom.unit * (BEAD_RADIUS + BEAD_GROWTH * g))
            val alpha = ((BEAD_REST + (1 - BEAD_REST) * g) * dim).coerceAtMost(1f)
            out.sprite(beadX[i], beadY[i], beadZ[i], radius, beadColor[i], alpha, crisp = true)
        }
        out.endGroup(ScenePasses.CORES)
    }

    private fun anchor(scene: SceneModel, light: SceneLight, loom: Loom, dim: Float, out: DisplayList) {
        if (scene.handover.draws(instance, scene.anchor?.node ?: ANCHORLESS)) {
            loom.anchor(bead)
            val color = desaturate(colors.anchor(scene, light), sat)
            out.ring(bead, loom.unit * ANCHOR_RADIUS, loom.dp, color, ANCHOR_ALPHA * dim, dashes = 0)
        }
        out.endGroup(ScenePasses.ANCHOR)
    }

    /** A thin ring out from a bead for a packet heard, wider (unless motion is reduced) and fainter as it ages. */
    private fun rings(scene: SceneModel, loom: Loom, lift: Double, dim: Float, out: DisplayList) {
        for (r in scene.ripples) {
            val t = scene.progress(r).toFloat()
            val alpha = RING_ALPHA * r.strength * (1 - t) * (1 - t) * dim / (1 + r.echo)
            val strand = if (alpha > 0f) drawn(scene, r.node) else null
            if (strand == null) continue
            loom.hang(strand, strand.swing(instance.seconds), lift, top, bead)
            val radius = loom.unit * (RING_START + RING_GROWTH * scene.spread(r).toFloat())
            out.ring(bead, radius, loom.dp, desaturate(colors.node(r.node), sat), alpha, dashes = 0)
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
        const val STRAND_REST = 0.16f
        const val STRAND_GLOW = 0.4f
        const val BEAD_RADIUS = 0.004f
        const val BEAD_GROWTH = 0.006f
        const val BEAD_REST = 0.4f
        const val ANCHOR_RADIUS = 0.018f
        const val ANCHOR_ALPHA = 0.5f
        const val RING_START = 0.008f
        const val RING_GROWTH = 0.08f
        const val RING_ALPHA = 0.55f
    }
}
