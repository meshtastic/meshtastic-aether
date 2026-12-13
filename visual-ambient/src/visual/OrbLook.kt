package org.meshtastic.aether.visual

/**
 * How one orb looks this frame, in units of the cloud's radius: the one place the screen renderer and the spatial
 * frame (headset and phone AR) work it out, so a change to the look reaches both. Filled in place, so a frame
 * allocates nothing.
 */
internal class OrbLook(private val ambient: AmbientLook) {
    /** The core's and the halo's colors as ARGB. */
    var color = WHITE
        private set
    var haloColor = WHITE
        private set

    /** The halo sprite's radius before the renderer's own scale. */
    var haloRadius = 0f
        private set
    var haloAlpha = 0f
        private set

    /** The core's radius before breath, the renderer's scale and the role's size; the screen keeps a floor on it. */
    var coreGlowRadius = 0f
        private set

    /** What multiplies [coreGlowRadius] after the floor: the breath and the role's core size. */
    var coreScale = 0f
        private set
    var coreAlpha = 0f
        private set

    /** Works out [o]'s look at [depthT] (0 near, 1 far) with [colors] and [saturation] for [scene]. */
    fun fill(scene: SceneModel, o: Orb, depthT: Double, colors: SceneColors, saturation: Double) {
        val g = scene.glow(o)
        val breath = ambient.breath(o.node).toFloat()
        val st = ambient.style(o)
        val lift = (st.brightness * st.flicker * scene.params.rhythm.fade(o.node)).toFloat()
        val coolMix = CloudMotion.coolMix(depthT)
        color = cool(desaturate(colors.node(o.node), saturation), coolMix)
        haloColor = if (st.haloHueDegrees == 0) {
            color
        } else {
            cool(desaturate(colors.shifted(o.node, st.haloHueDegrees), saturation), coolMix)
        }
        haloRadius = HALO_RADIUS * (1f + g.toFloat()) * breath * st.haloScale.toFloat() * HALO_SPRITE_SPREAD
        haloAlpha = (orbHaloAlpha(g) * CloudMotion.brightness(depthT) * lift).coerceAtMost(ORB_ALPHA_CAP / 2)
        coreGlowRadius = CORE_RADIUS * (CORE_REST + g.toFloat() * CORE_GLOW_GROWTH)
        coreScale = breath * st.coreSize.toFloat()
        coreAlpha = (CloudMotion.shadeAlpha(orbCoreAlpha(g), depthT) * st.coreAlpha.toFloat() * lift)
            .coerceAtMost(ORB_ALPHA_CAP)
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
