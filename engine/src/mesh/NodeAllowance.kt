package org.meshtastic.aether.mesh

import kotlin.concurrent.Volatile

/**
 * How many nodes the scene can draw at its full frame rate, as the renderer last measured. A broker's [NodeWindow]
 * lets in this many, so a phone that holds thousands of orbs at 60 fps gets them and a TV that already strains gets no
 * more than a busy local mesh. Written by the render loop, read by the window's collector.
 */
object NodeAllowance {
    /** A busy local mesh: never fewer, whatever the frame rate, so a slow device still hears its region. */
    const val FLOOR = 200

    @Volatile
    var nodes: Int = FLOOR
        set(value) {
            field = value.coerceAtLeast(FLOOR)
        }
}
