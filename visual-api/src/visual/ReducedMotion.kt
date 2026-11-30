package org.meshtastic.aether.visual

import kotlin.concurrent.Volatile

/**
 * Whether the platform asks for reduced motion: Android's Remove animations, iOS's and macOS's Reduce Motion, GNOME's
 * animations switch, and the browser's `prefers-reduced-motion`. A host keeps it current here; the engine hands it to
 * the [SceneModel] each tick, so the flat scene and every spatial view follow it, and the HUD reads it to only fade.
 * Written by the host's UI thread, read by the engine and the HUD.
 */
object ReducedMotion {
    @Volatile
    var enabled: Boolean = false

    /** Under reduced motion the cloud turns at this share of its speed. */
    const val TURN_SCALE = 0.5

    /** Under reduced motion a ripple stays at this share of its full reach and only fades. */
    const val RIPPLE_SPREAD = 0.5
}
