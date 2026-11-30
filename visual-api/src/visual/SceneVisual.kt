package org.meshtastic.aether.visual

import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.theme.SceneLight

/**
 * A way the scene can look, as a [org.meshtastic.aether.music.MusicGenre] is a way it can sound: the visual lays out
 * the scene's nodes, moves them and draws them, and the scene keeps only what the mesh and the music told it.
 */
interface SceneVisual {
    val id: String
    val name: String
    val description: String

    /** True while the visual is a draft: only the `--visual` flag and the tools reach it, never the picker. */
    val experimental: Boolean get() = false

    /** A fresh instance for one scene, with its own layout, motion and look state. */
    fun create(): VisualInstance
}

/**
 * One scene's visual. The scene calls the hooks on the audio clock from [SceneModel.update] and
 * [SceneModel.onTexture]; each view draws through its own [FlatView] or [SpatialView], so a view on another thread
 * shares no scratch buffers.
 */
interface VisualInstance {
    /** Which way the picture turns now, for the debug overlay: 1 clockwise, -1 counter-clockwise, null for neither. */
    val turningDirection: Int? get() = null

    /** The music's texture changed: its key, brightness and layer levels. */
    fun onTexture(texture: Texture)

    /** A packet from [node] sounds now at [strength] 0..1; its echoes do not call this. */
    fun onPacket(scene: SceneModel, node: Long, strength: Float)

    /** Nodes joined, left or moved, or the view's aspect changed: lay the scene out again. */
    fun onLayout(scene: SceneModel)

    /** Advances the visual's own motion and easing by [dtSeconds]. */
    fun step(scene: SceneModel, dtSeconds: Double)

    fun flatView(): FlatView

    fun spatialView(): SpatialView
}

/** Draws the scene for a flat view. */
fun interface FlatView {
    /**
     * Fills [out] with the scene at [tSeconds] in [light] for a [width] by [height] frame where one dp is [dp] pixels.
     * It must not allocate on a steady frame.
     */
    @Suppress("LongParameterList")
    fun emit(
        scene: SceneModel,
        light: SceneLight,
        tSeconds: Double,
        width: Float,
        height: Float,
        dp: Float,
        out: DisplayList,
    )
}

/** Draws the scene for a headset, AR or browser view, in metres around a viewer on the anchor; see [SpatialLayout]. */
fun interface SpatialView {
    /** Fills [out] with the scene at [tSeconds] in [light]. It must not allocate on a steady frame. */
    fun emit(scene: SceneModel, light: SceneLight, tSeconds: Double, out: DisplayList)
}
