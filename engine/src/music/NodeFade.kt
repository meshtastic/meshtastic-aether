package org.meshtastic.aether.music

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * How fast a groove genre lets a node's part (a loop, an arp step, a melody note, a chop) fade after the node is
 * heard. Each genre has its own fade for a busy mesh, about 20 to 40 seconds. On a quiet mesh that is shorter than the
 * gap between packets, so every part was gone before the next node spoke and the mesh barely showed in the music. The
 * fade stretches to hold about the last [PACKETS_HELD] packets' worth of time, up to [MAX_FADE_SECONDS], and never
 * runs faster than the genre's own.
 */
object NodeFade {
    /** A part lasts about as long as this many of the mesh's average gaps between packets. */
    const val PACKETS_HELD = 3.0

    /** The longest a part takes to fade, however quiet the mesh. */
    const val MAX_FADE_SECONDS = 240.0

    private const val SECONDS_PER_MINUTE = 60.0

    /**
     * The decay to apply once every [stepSeconds]: [base], the genre's own, or slower when the mesh at
     * [packetsPerMinute] is quiet, so a part falls from full to [floor] over the stretched fade.
     */
    fun decay(base: Float, floor: Float, stepSeconds: Double, packetsPerMinute: Double): Float {
        require(base in 0f..1f && floor > 0f && floor < 1f && stepSeconds > 0.0)
        val fadeSeconds = if (packetsPerMinute > 0.0) {
            min(MAX_FADE_SECONDS, PACKETS_HELD * SECONDS_PER_MINUTE / packetsPerMinute)
        } else {
            MAX_FADE_SECONDS
        }
        val held = exp(ln(floor.toDouble()) * stepSeconds / fadeSeconds).toFloat()
        return max(base, held)
    }
}
