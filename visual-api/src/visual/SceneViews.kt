package org.meshtastic.aether.visual

import org.meshtastic.aether.theme.SceneLight

/**
 * Keeps a view's [V] for each visual the scene draws with: one, or two while one fades into the other. A host keeps
 * one per view, so views on different threads share nothing.
 */
private class ViewPair<V : Any>(private val make: (VisualInstance) -> V) {
    private var a: VisualInstance? = null
    private var av: V? = null
    private var b: VisualInstance? = null
    private var bv: V? = null

    /** [instance]'s view, made the first time, in the slot [keep] does not hold. */
    fun of(instance: VisualInstance, keep: VisualInstance?): V = when {
        a === instance -> av!!

        b === instance -> bv!!

        a !== keep -> make(instance).also {
            a = instance
            av = it
        }

        else -> make(instance).also {
            b = instance
            bv = it
        }
    }
}

/** Draws a scene for a flat view through its visual, or through both visuals while one fades into the other. */
class FlatScene {
    private val views = ViewPair { it.flatView() }
    private val leaving = DisplayList()

    /** Fills [out] with [scene]; see [FlatView.emit]. It must not allocate on a steady frame. */
    @Suppress("LongParameterList")
    fun emit(
        scene: SceneModel,
        light: SceneLight,
        tSeconds: Double,
        width: Float,
        height: Float,
        dp: Float,
        out: DisplayList,
    ) {
        val now = scene.visual
        val gone = scene.leaving
        views.of(now, gone).emit(scene, light, tSeconds, width, height, dp, out)
        if (gone == null) return
        views.of(gone, now).emit(scene, light, tSeconds, width, height, dp, leaving)
        out.fadeFrom(leaving, scene.handover.share(now))
    }
}

/** Draws a scene for a headset, AR or browser view, as [FlatScene] does for a flat one. */
class SpatialScene {
    private val views = ViewPair { it.spatialView() }
    private val leaving = DisplayList()

    /** Fills [out] with [scene]; see [SpatialView.emit]. It must not allocate on a steady frame. */
    fun emit(scene: SceneModel, light: SceneLight, tSeconds: Double, out: DisplayList) {
        val now = scene.visual
        val gone = scene.leaving
        views.of(now, gone).emit(scene, light, tSeconds, out)
        if (gone == null) return
        views.of(gone, now).emit(scene, light, tSeconds, leaving)
        out.fadeFrom(leaving, scene.handover.share(now))
    }
}
