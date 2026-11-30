package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Texture

/**
 * The mesh as a contour map: lines of equal height drawn from the altitudes nodes report, slowly creeping uphill,
 * each node a small ring on the map and a thin ring going out when it is heard. Lines and rings only, no glow. In the
 * spatial view each line stands at its own height, so the viewer stands among rings stacked like terraces.
 */
object ContourVisual : SceneVisual {
    override val id = "contour"
    override val name = "Contour"
    override val description = "Slow contour lines of the mesh's terrain, each node a small ring."

    /** A draft until both review clips and a phone AR run have been seen. */
    override val experimental = true

    override fun create(): VisualInstance = ContourInstance()
}

/** One node's mark on the map: its place in the disc. Kept in the node's [Orb.visualState] under [ContourVisual]. */
internal class Mark : DiscPoint()

/** One scene's map: where each node stands, the terrain their altitudes make and the clock the lines creep on. */
internal class ContourInstance : VisualInstance {
    val field = AltitudeField()

    override fun onTexture(texture: Texture) = Unit

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, ContourVisual) { Mark() }
        field.rebuild(scene)
    }

    /** Under reduced motion the terrain still settles when nodes move, but the lines stop creeping. */
    override fun step(scene: SceneModel, dtSeconds: Double) = field.step(dtSeconds, creep = !scene.reducedMotion)

    override fun flatView(): FlatView {
        val ground = FlatGround(field.size)
        val emitter = ContourEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            ground.begin(width, height, dp)
            emitter.emit(scene, light, ground, out)
        }
    }

    override fun spatialView(): SpatialView {
        val ground = SpatialGround(field.size)
        val emitter = ContourEmitter(this)
        return SpatialView { scene, light, _, out -> emitter.emit(scene, light, ground, out) }
    }
}
