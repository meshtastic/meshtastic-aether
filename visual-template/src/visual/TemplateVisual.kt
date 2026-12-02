package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The template visual: one soft dot per node on a ring, a line for each link and a ring for each packet heard. It is
 * the least a visual must do, written to be copied; `docs/visuals.md` explains each rule it follows.
 */
object TemplateVisual : SceneVisual {
    override val id = "template"
    override val name = "Template"

    /** How it looks, never what moves it. */
    override val description = "One soft dot for each node on a quiet ring."

    /** A new visual starts as a draft: only `--visual` and the tools reach it until it has been seen. */
    override val experimental = true

    override fun create(): VisualInstance = TemplateInstance()
}

/** One scene's template visual. The scene calls these on the audio clock; nothing here reads a wall clock. */
internal class TemplateInstance : VisualInstance {
    override fun onTexture(texture: Texture) = Unit

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit

    /** Nodes joined, left or moved: give each node its place, kept in its state slot under this visual. */
    override fun onLayout(scene: SceneModel) {
        for (o in scene.orbs) {
            if (o.visualState(TemplateVisual) == null) o.setVisualState(TemplateVisual, Dot(o.node))
        }
    }

    override fun step(scene: SceneModel, dtSeconds: Double) = Unit

    override fun flatView(): FlatView {
        val emitter = TemplateEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            emitter.emit(scene, light, width / 2, height / 2, minOf(width, height) / 2 * FILL, dp, false, out)
        }
    }

    /** A spatial view works in metres around a viewer standing on the anchor; see [SpatialLayout]. */
    override fun spatialView(): SpatialView {
        val emitter = TemplateEmitter(this)
        return SpatialView { scene, light, _, out ->
            emitter.emit(scene, light, 0f, 0f, SpatialLayout.SIZE_METERS.toFloat(), METERS_PER_DP, true, out)
        }
    }

    private companion object {
        const val FILL = 0.8f
        const val METERS_PER_DP = SpatialLayout.METERS_PER_DP.toFloat()
    }
}

/** A node's place on the ring, fixed by its node number. */
internal class Dot(node: Long) {
    private val angle = SceneModel.unit(Rng.mix(node)) * 2 * PI
    val x = cos(angle)
    val y = sin(angle)
}

/**
 * Fills the display list: the backdrop from the brightness level, then one group per kind of primitive. It draws only
 * the nodes [SceneModel.handover] gives [instance], so a switch of visual hands each node over at its own moment, and
 * it allocates nothing on a steady frame.
 */
internal class TemplateEmitter(private val instance: TemplateInstance) {
    private val colors = SceneColors()
    private val a = Placed()
    private val b = Placed()

    @Suppress("LongParameterList")
    fun emit(
        scene: SceneModel,
        light: SceneLight,
        cx: Float,
        cy: Float,
        unit: Float,
        dp: Float,
        spatial: Boolean,
        out: DisplayList,
    ) {
        colors.use(light)
        out.clear()
        val dim = light.dim(scene.minuteOfDay).toFloat()
        val sat = scene.saturation
        out.top = DisplayList.mix(DisplayList.BLACK, light.backgroundTop, dim)
        out.bottom = DisplayList.mix(DisplayList.BLACK, light.backgroundBottom, dim)
        out.keepBlack = light.keepBlack
        val edgeColor = desaturate(light.edge, sat)
        for (e in scene.edges) {
            val drawn = scene.handover.draws(instance, e.a)
            if (drawn && place(scene, e.a, cx, cy, unit, spatial, a) && place(scene, e.b, cx, cy, unit, spatial, b)) {
                out.line(a, b, edgeColor, (scene.edgeStrength(e) * EDGE_ALPHA).toFloat() * dim, dp)
            }
        }
        out.endGroup(ScenePasses.EDGES)
        for (o in scene.orbs) {
            if (scene.handover.draws(instance, o.node) && place(scene, o.node, cx, cy, unit, spatial, a)) {
                val g = scene.glow(o).toFloat()
                out.sprite(a, unit * DOT_RADIUS * (1 + g), desaturate(colors.node(o.node), sat), g * dim, false)
            }
        }
        out.endGroup(ScenePasses.CORES, softPass = ScenePasses.HALOS, lowResSoft = true)
        for (r in scene.ripples) {
            if (scene.handover.draws(instance, r.node) && place(scene, r.node, cx, cy, unit, spatial, a)) {
                val t = scene.progress(r).toFloat()
                val radius = unit * RING_REACH * scene.spread(r).toFloat()
                out.ring(a, radius, dp, desaturate(colors.node(r.node), sat), (1 - t) * r.strength * dim, dashes = 0)
            }
        }
        out.endGroup(ScenePasses.RIPPLES)
    }

    /** Places [node]'s dot into [out] (our own node at the centre); false while it has none. */
    @Suppress("LongParameterList")
    private fun place(
        scene: SceneModel,
        node: Long,
        cx: Float,
        cy: Float,
        unit: Float,
        spatial: Boolean,
        out: Placed,
    ): Boolean {
        val dot = if (node == scene.anchor?.node) null else scene.orb(node)?.visualState(TemplateVisual) as? Dot
        val known = dot != null || node == scene.anchor?.node
        if (spatial) {
            out.x = (dot?.x ?: 0.0) * unit
            out.y = if (dot == null) 0.0 else SpatialLayout.EYE_METERS
            out.z = (dot?.y ?: 0.0) * unit
        } else {
            out.x = cx + (dot?.x ?: 0.0) * unit
            out.y = cy + (dot?.y ?: 0.0) * unit
            out.z = 0.0
        }
        return known
    }

    private companion object {
        const val EDGE_ALPHA = 0.2
        const val DOT_RADIUS = 0.02f
        const val RING_REACH = 0.1f
    }
}
