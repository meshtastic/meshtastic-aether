package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Places a mono voice on a [ChannelLayout]'s speakers as one gain per channel.
 *
 * Stereo is the constant-power pan the synths have always used, from the note's pan alone, so the stereo mix is
 * unchanged. Surround places a voice by its azimuth (radians clockwise from front, which is north) with pairwise 2D
 * vector base amplitude panning (Pulkki, "Virtual sound source positioning using vector base amplitude panning",
 * JAES 1997) across the speakers around the listener, normalized to constant power. The LFE takes no placed voice.
 * A voice with no azimuth (NaN), as the bed and nodes with no position are, is placed by its pan on the front arc:
 * -1 at the front left speaker, 0 at the center, 1 at the front right.
 *
 * The speaker table is built once; [gains] allocates nothing.
 */
class SpeakerPanner(val layout: ChannelLayout) {
    // The speakers that take placed voices, sorted by azimuth, with their channel index and unit vectors.
    private val ring: IntArray
    private val ringAzimuth: DoubleArray
    private val ringX: DoubleArray
    private val ringY: DoubleArray

    init {
        val placed = layout.speakers.withIndex().filter { !it.value.isLfe }
            .sortedBy { it.value.azimuthDegrees!! }
        ring = IntArray(placed.size) { placed[it].index }
        ringAzimuth = DoubleArray(placed.size) { placed[it].value.azimuthDegrees!! * DEG }
        ringX = DoubleArray(placed.size) { sin(ringAzimuth[it]) }
        ringY = DoubleArray(placed.size) { cos(ringAzimuth[it]) }
    }

    /** Writes the gain for each of [layout]'s channels into [out] for a voice at [azimuth] radians or [pan]. */
    fun gains(azimuth: Float, pan: Float, out: FloatArray) {
        out.fill(0f, 0, layout.channels)
        val p = if (pan.isNaN()) 0f else pan.coerceIn(-1f, 1f)
        if (layout == ChannelLayout.Stereo) {
            val angle = (p + 1f) * PAN_TO_ANGLE
            out[0] = cos(angle)
            out[1] = sin(angle)
            return
        }
        val az = if (azimuth.isNaN()) p * FRONT_HALF_ARC else wrap(azimuth.toDouble())
        place(az, out)
    }

    private fun place(az: Double, out: FloatArray) {
        val n = ring.size
        // The pair whose arc holds az: the last speaker at or before it, and the next one round the circle.
        var a = n - 1
        for (i in 0 until n) if (ringAzimuth[i] <= az) a = i
        val b = (a + 1) % n
        val x = sin(az)
        val y = cos(az)
        // Solve g_a * l_a + g_b * l_b = p for the pair's 2x2 base.
        val det = ringX[a] * ringY[b] - ringX[b] * ringY[a]
        var ga = (x * ringY[b] - y * ringX[b]) / det
        var gb = (ringX[a] * y - ringY[a] * x) / det
        if (ga < 0.0) ga = 0.0
        if (gb < 0.0) gb = 0.0
        val norm = sqrt(ga * ga + gb * gb)
        if (norm < TINY) {
            out[ring[a]] = 1f
            return
        }
        out[ring[a]] = (ga / norm).toFloat()
        out[ring[b]] += (gb / norm).toFloat()
    }

    private companion object {
        const val DEG = PI / 180.0

        /** Constant-power pan: a pan of -1..1, plus one, times this is the angle 0..pi/2. */
        const val PAN_TO_ANGLE = PI.toFloat() / 4f

        /** A pan of 1 reaches the front right speaker, 30 degrees off center. */
        const val FRONT_HALF_ARC = 30.0 * DEG
        const val TINY = 1e-12

        /** [radians] into -pi..pi. */
        fun wrap(radians: Double): Double = atan2(sin(radians), cos(radians))
    }
}
