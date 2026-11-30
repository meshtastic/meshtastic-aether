package org.meshtastic.aether.synth

import org.meshtastic.aether.music.Ornaments
import kotlin.concurrent.Volatile
import kotlin.math.sin

/**
 * Where the listener faces, for a view that knows: a phone's AR view sets [heading] as the phone turns, so a node keeps
 * sounding from its bearing in the room. Every voice reads it when a note starts, so a note keeps the place it began
 * at. NaN, the default, is a listener facing north, and every note plays exactly as composed.
 */
object Listener {
    /** Radians clockwise from north that the listener faces, or NaN when no view tracks it. */
    @Volatile var heading: Float = Float.NaN

    /** [azimuth], radians clockwise from north, as a listener facing [heading] hears it; unchanged if either is NaN. */
    fun turnedAzimuth(azimuth: Float, heading: Float): Float =
        if (heading.isNaN() || azimuth.isNaN()) azimuth else azimuth - heading

    /**
     * The stereo pan of a note at [azimuth] for a listener facing [heading]: the composer's pan law
     * ([Ornaments.MAX_PAN] times the sine of the bearing) on the turned bearing, so a node to the right moves to the
     * left as the listener turns past it. [pan] unchanged when either angle is NaN.
     */
    fun turnedPan(pan: Float, azimuth: Float, heading: Float): Float =
        if (heading.isNaN() || azimuth.isNaN()) pan else Ornaments.MAX_PAN * sin(azimuth - heading)
}
