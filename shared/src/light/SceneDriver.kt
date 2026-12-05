package org.meshtastic.aether.light

import org.meshtastic.aether.visual.SceneModel

/**
 * Advances a scene that no view is drawing: once [staleFrames] pass with no update, it updates every call until a view
 * moves the scene again, so a ripple or a note pulse shows on the call after it is due rather than when the scene next
 * goes stale.
 */
internal class SceneDriver(private val staleFrames: Long) {
    private var lastSet = Long.MIN_VALUE

    fun advance(scene: SceneModel, frame: Long) {
        if (scene.lastFrame == lastSet || frame - scene.lastFrame > staleFrames) {
            scene.update(frame)
            lastSet = frame
        }
    }
}
