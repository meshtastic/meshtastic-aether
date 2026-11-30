package org.meshtastic.aether.visual

import kotlin.concurrent.Volatile

/**
 * The refresh rate of the display the app's window is on, in hertz, as the platform reports it; 0 while the host
 * reports none. A host that knows its display's rate keeps it current here (Android reads it from the window's
 * display and follows mode changes), so the [NodeBudget] judges frames against the real refresh period instead of
 * guessing it from frame times. Written by the host's UI thread, read by the render loop.
 */
object DisplayRefresh {
    @Volatile
    var hz: Float = 0f
}
