package org.meshtastic.aether.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Encodes frames rendered for [source]'s speakers into first-order ambisonics, AmbiX order and normalization (ACN
 * channels W, Y, Z, X; SN3D), for an output that renders a sound field itself, such as Android XR's world-locked one.
 *
 * Each speaker is a virtual source at its azimuth on the horizon, so every genre's surround mix carries over unchanged
 * and first order's broad image costs nothing a finer encoding would keep. The LFE is dropped: the mains are full
 * range. [yaw] turns the whole field about the vertical axis, so the front (north) can face wherever the scene's north
 * does. Allocates nothing after construction.
 */
class AmbisonicEncoder(val source: ChannelLayout) {
    private val cosAz = DoubleArray(source.channels)
    private val sinAz = DoubleArray(source.channels)
    private val placed = BooleanArray(source.channels)

    // The X and Y gains of each speaker after the current yaw, refreshed by [yaw].
    private val gx = FloatArray(source.channels)
    private val gy = FloatArray(source.channels)

    /**
     * Radians the field turns counter-clockwise seen from above (toward the listener's left), as a scene's yaw about
     * its up axis does.
     */
    var yaw: Double = 0.0
        set(value) {
            field = value
            val c = cos(value)
            val s = sin(value)
            for (i in 0 until source.channels) {
                if (!placed[i]) continue
                gx[i] = ((cosAz[i] * c - sinAz[i] * s) * SCALE).toFloat()
                gy[i] = ((sinAz[i] * c + cosAz[i] * s) * SCALE).toFloat()
            }
        }

    init {
        for ((c, s) in source.speakers.withIndex()) {
            val az = s.azimuthDegrees ?: continue
            placed[c] = true
            // The layout's azimuth runs clockwise from front; ambisonics runs counter-clockwise, Y to the left.
            cosAz[c] = cos(az * DEG)
            sinAz[c] = -sin(az * DEG)
        }
        yaw = 0.0
    }

    /** Encodes [frames] interleaved frames of [input] ([source]'s channels) into [out], [CHANNELS] per frame. */
    fun encode(input: FloatArray, out: FloatArray, frames: Int) {
        val n = source.channels
        for (f in 0 until frames) {
            var w = 0f
            var y = 0f
            var x = 0f
            val base = f * n
            for (c in 0 until n) {
                if (!placed[c]) continue
                val s = input[base + c]
                w += s * W_GAIN
                y += s * gy[c]
                x += s * gx[c]
            }
            val o = f * CHANNELS
            out[o + ACN_W] = w
            out[o + ACN_Y] = y
            out[o + ACN_Z] = 0f
            out[o + ACN_X] = x
        }
    }

    companion object {
        /** First order: W, Y, Z and X. */
        const val CHANNELS = 4

        // ACN channel numbers: the horizon carries W, Y and X; Z, height, stays silent.
        private const val ACN_W = 0
        private const val ACN_Y = 1
        private const val ACN_Z = 2
        private const val ACN_X = 3

        private const val DEG = PI / 180.0

        /**
         * -3 dB on every component: a voice panned at constant power between two speakers sums to at most root two in
         * W, so this keeps one voice's W at or under its level in the speaker mix.
         */
        private val SCALE = 1.0 / sqrt(2.0)
        private val W_GAIN = SCALE.toFloat()
    }
}
