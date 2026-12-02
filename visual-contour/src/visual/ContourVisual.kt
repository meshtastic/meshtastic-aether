package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Texture
import kotlin.math.exp

/**
 * The mesh as a contour map: lines of equal height drawn from the altitudes nodes report, slowly creeping uphill,
 * each node a small ring on the map and a thin ring going out when it is heard. Lines and rings only, no glow. In the
 * spatial view each line stands at its own height, so the viewer stands among rings stacked like terraces.
 */
object ContourVisual : SceneVisual {
    override val id = "contour"
    override val name = "Contour"
    override val description = "Slow contour lines of the mesh's terrain, each node a small ring."

    override fun create(): VisualInstance = ContourInstance()
}

/**
 * One node's mark on the map: its place in the disc ([DiscPoint]), per-node styling and transient packet pulse.
 * Kept in the node's [Orb.visualState] under [ContourVisual].
 */
internal class Mark : DiscPoint() {
    val style = NodeStyle()

    /** Transient highlight boost 0..1 when its node is heard, decaying exponentially. */
    var pulse = 0.0
        private set

    fun bump(strength: Float) {
        val add = strength.toDouble().coerceIn(0.0, 1.0) * PULSE_GAIN
        pulse = (pulse + add).coerceAtMost(1.0)
    }

    fun step(o: Orb, dtSeconds: Double, glide: Double) {
        ease(glide)
        style.step(o, dtSeconds)
        if (pulse > 0.0 && dtSeconds > 0.0) {
            pulse *= exp(-dtSeconds / PULSE_TAU_SECONDS)
            if (pulse < PULSE_EPSILON) pulse = 0.0
        }
    }

    private companion object {
        const val PULSE_GAIN = 0.85
        const val PULSE_TAU_SECONDS = 2.4
        const val PULSE_EPSILON = 1e-4
    }
}

/** One scene's map: where each node stands, the terrain their altitudes make and the clocks the lines creep on. */
internal class ContourInstance : VisualInstance {
    val field = AltitudeField()
    val atmosphere = VisualAtmosphere()

    override fun onTexture(texture: Texture) = atmosphere.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
        (scene.orb(node)?.visualState(ContourVisual) as? Mark)?.bump(strength)
    }

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, ContourVisual) { Mark() }
        field.rebuild(scene)
    }

    /** Under reduced motion the terrain still settles when nodes move, but the lines stop creeping. */
    override fun step(scene: SceneModel, dtSeconds: Double) {
        atmosphere.step(scene, dtSeconds)
        field.step(dtSeconds, creep = !scene.reducedMotion, creepScale = atmosphere.drift.scale)
        val glide = DiscLayout.glideFactor(dtSeconds)
        for (o in scene.orbs) {
            (o.visualState(ContourVisual) as? Mark)?.step(o, dtSeconds, glide)
        }
    }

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
