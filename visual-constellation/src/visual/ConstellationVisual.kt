package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Texture

/**
 * The second visual: the mesh as a still night sky. Each node is a fixed point of light, placed by its bearing and
 * distance from our node, that brightens when heard; links are faint lines, and a packet heard sends a thin ring out
 * from its star. Nothing turns or drifts, which sets it apart from [AmbientVisual]'s cloud.
 */
object ConstellationVisual : SceneVisual {
    override val id = "constellation"
    override val name = "Constellation"
    override val description = "Still points of light on a night sky, joined by faint lines."

    override fun create(): VisualInstance = ConstellationInstance()
}

/** One scene's sky: where each star stands, and the slow clocks and atmosphere its twinkle runs on. */
internal class ConstellationInstance : VisualInstance {
    val atmosphere = VisualAtmosphere()

    /** Seconds of the visual's own breath clock, for the twinkle. */
    val seconds: Double get() = atmosphere.breath.seconds

    override fun onTexture(texture: Texture) = atmosphere.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
        (scene.orb(node)?.visualState(ConstellationVisual) as? Star)?.flare(strength)
    }

    override fun onLayout(scene: SceneModel) = StarLayout.place(scene, ConstellationVisual)

    override fun step(scene: SceneModel, dtSeconds: Double) {
        atmosphere.step(scene, dtSeconds)
        val glide = DiscLayout.glideFactor(dtSeconds)
        for (o in scene.orbs) {
            (o.visualState(ConstellationVisual) as? Star)?.step(o, dtSeconds, glide)
        }
    }

    override fun flatView(): FlatView {
        val space = FlatSky()
        val emitter = StarEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            space.begin(width, height, dp)
            emitter.emit(scene, light, space, out)
        }
    }

    override fun spatialView(): SpatialView {
        val space = DomeSky()
        val emitter = StarEmitter(this)
        return SpatialView { scene, light, _, out -> emitter.emit(scene, light, space, out) }
    }
}
