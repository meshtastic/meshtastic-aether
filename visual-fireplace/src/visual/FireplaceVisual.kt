package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.music.Texture
import kotlin.math.TAU
import kotlin.math.exp

/**
 * A hearth: a bed of coals with a fire burning over it, a grid of heat rising from the bed. Each node is an ember in
 * the bed at its bearing from our own node, nearer the heart the nearer it is, glowing brighter when heard and sending
 * a spark up with each packet. Our own node is the heart of the fire. In spatial views the hearth is a fire pit on
 * the floor ahead of the viewer.
 */
object FireplaceVisual : SceneVisual {
    override val id = "fireplace"
    override val name = "Fireplace"

    /** How it looks, never what moves it. */
    override val description = "A fire burning over a bed of glowing embers."

    override fun create(): VisualInstance = FireplaceInstance()
}

/** One node's ember: its place in the bed ([DiscPoint]) and the phase its glow flickers on. */
internal class Coal(node: Long) : DiscPoint() {
    val phase: Double = SceneModel.unit(Rng.mix(node + PHASE_SALT)) * TAU
    val rate: Double = FLICKER_HZ * (1 + FLICKER_JITTER * (2 * SceneModel.unit(Rng.mix(node + RATE_SALT)) - 1))

    private companion object {
        const val PHASE_SALT = 41
        const val RATE_SALT = 42
        const val FLICKER_HZ = 0.35
        const val FLICKER_JITTER = 0.4
    }
}

/** One scene's hearth: where each ember lies, the flames, and how hard the fire is burning. */
internal class FireplaceInstance : VisualInstance {
    val atmosphere = VisualAtmosphere()
    val grid = HeatGrid(FIRE_SEED)

    /** Seconds of fire time, slowed under reduced motion. */
    var seconds = 0.0
        private set

    /** 0..1: how much higher than its rest the fire is burning, raised by each packet and settling back. */
    var blaze = 0.0
        private set

    override fun onTexture(texture: Texture) = atmosphere.onTexture(texture)

    override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
        // Each packet closes part of the gap to full blaze, so a busy mesh burns high without pinning it there.
        blaze += BLAZE_PER_PACKET * strength.coerceIn(0f, 1f) * (1 - blaze)
    }

    override fun onLayout(scene: SceneModel) {
        DiscLayout.place(scene, FireplaceVisual, scatterUnplaced = true) { Coal(it.node) }
    }

    /** Under reduced motion the fire burns at [turnScale] of its pace. */
    override fun step(scene: SceneModel, dtSeconds: Double) {
        atmosphere.step(scene, dtSeconds)
        if (dtSeconds <= 0.0) return
        val fireDt = dtSeconds * scene.turnScale
        seconds += fireDt
        kindle(scene)
        grid.advance(fireDt, blaze)
        blaze *= exp(-dtSeconds / BLAZE_SECONDS)
        val glide = DiscLayout.glideFactor(dtSeconds)
        for (o in scene.orbs) (o.visualState(FireplaceVisual) as? Coal)?.ease(glide)
    }

    /**
     * Each node's coals heat the grid's bed under the column they lie over: a quiet one a little, a heard one in full,
     * each by its share of the mesh so a thousand nodes do not make a wall of fire.
     */
    private fun kindle(scene: SceneModel) {
        grid.clearEmbers()
        val share = HeatGrid.emberShare(scene.orbs.size)
        for (o in scene.orbs) {
            val coal = o.visualState(FireplaceVisual) as? Coal
            if (coal == null || !scene.handover.draws(this, o.node)) continue
            grid.addEmber(fireColumn(coal.shownX), (IDLE_EMBER + (1 - IDLE_EMBER) * heard(scene.glow(o))) * share)
        }
    }

    override fun flatView(): FlatView {
        val space = FlatHearth()
        val emitter = FireplaceEmitter(this)
        return FlatView { scene, light, _, width, height, dp, out ->
            space.begin(width, height, dp)
            emitter.emit(scene, light, space, out)
        }
    }

    override fun spatialView(): SpatialView {
        val space = PitHearth()
        val emitter = FireplaceEmitter(this)
        return SpatialView { scene, light, _, out -> emitter.emit(scene, light, space, out) }
    }

    private companion object {
        const val FIRE_SEED = 0xF12EL
        const val BLAZE_PER_PACKET = 0.05
        const val BLAZE_SECONDS = 4.0

        /** The share of a heard coal's heat a quiet one still feeds, so each node keeps a small flame. */
        const val IDLE_EMBER = 0.4
    }
}

/** 0..1 of how recently a node was heard, from its [glow]: 0 for a quiet node, 1 at a packet. */
internal fun heard(glow: Double): Double =
    ((glow - SceneModel.IDLE_FLOOR) / (1 - SceneModel.IDLE_FLOOR)).coerceIn(0.0, 1.0)

/** The heat grid's column over a coal at disc x [shownX]. */
internal fun fireColumn(shownX: Double): Int =
    ((shownX * COAL_SPAN / FIRE_SPAN + 1) / 2 * HeatGrid.COLS).toInt().coerceIn(0, HeatGrid.COLS - 1)
