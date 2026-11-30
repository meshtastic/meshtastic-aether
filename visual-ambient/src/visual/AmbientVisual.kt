package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Texture

/** Today's look: a slowly turning cloud of glowing orbs laid out by true bearing around our node. */
object AmbientVisual : SceneVisual {
    override val id = "ambient"
    override val name = "Ambient"
    override val description = "A slowly turning cloud of glowing orbs, laid out by bearing around your node."

    override fun create(): VisualInstance = AmbientInstance()
}

/** One scene's ambient look; see [AmbientLook]. */
internal class AmbientInstance : VisualInstance {
    val look = AmbientLook(AmbientVisual)

    override val turningDirection: Int get() = look.rotation.direction

    override fun onTexture(texture: Texture) = look.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) = look.kick(scene.orb(node), strength)

    override fun onLayout(scene: SceneModel) = look.relayout(scene.orbs, scene.origin, scene.aspect)

    override fun step(scene: SceneModel, dtSeconds: Double) = look.step(scene, dtSeconds)

    override fun flatView(): FlatView {
        val space = ScreenSpace(look)
        val emitter = AmbientEmitter(look, this)
        return FlatView { scene, light, tSeconds, width, height, dp, out ->
            space.begin(scene, width, height, dp)
            emitter.emit(scene, light, tSeconds, space, out)
        }
    }

    override fun spatialView(): SpatialView {
        val space = MetricSpace(look)
        val emitter = AmbientEmitter(look, this)
        return SpatialView { scene, light, tSeconds, out ->
            space.begin(scene)
            emitter.emit(scene, light, tSeconds, space, out)
        }
    }
}

/** The scene's ambient look, for the ambient visual's own code and its tests. */
internal val SceneModel.look: AmbientLook get() = (visual as AmbientInstance).look

/** A scene at [sampleRate] that today's look draws. */
fun SceneModel(sampleRate: Int): SceneModel = SceneModel(sampleRate, AmbientVisual)
