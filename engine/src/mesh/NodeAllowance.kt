package org.meshtastic.aether.mesh

import kotlin.concurrent.Volatile

/**
 * How many nodes a broker's [NodeWindow] lets in: the frame-rate `NodeBudget` publishes it as it grows or shrinks the
 * count the scene draws at its pace, and the engine resets it to [FLOOR] when playback starts. Process-wide; the
 * window reads it again for each new node.
 */
object NodeAllowance {
    /** A busy local mesh: the value never goes below this, so a slow device still hears its region. */
    const val FLOOR = 200

    @Volatile
    var nodes: Int = FLOOR
        set(value) {
            field = value.coerceAtLeast(FLOOR)
        }
}
