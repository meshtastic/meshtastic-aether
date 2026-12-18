package org.meshtastic.aether.synth

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Look-ahead peak limiter over [channels] linked channels (stereo by default). The audio is delayed by [lookahead] - 1
 * frames; the gain needed to hold the window's largest peak on any channel at [THRESHOLD] is found by a sliding
 * minimum, released slowly, then smoothed by a boxcar of [lookahead] frames so it is already down when the peak
 * arrives. Every channel takes the same gain, so a peak on one speaker never moves the image. Below the threshold the
 * gain is exactly 1.
 */
class PeakLimiter(sampleRate: Int, val channels: Int = 2) {
    private val lookahead = max(2, (sampleRate * ATTACK_SECONDS).roundToInt())
    private val delay = FloatArray(lookahead * channels)
    private val target = FloatArray(lookahead)
    private val released = FloatArray(lookahead)
    private var pos = 0
    private var releaseState = 1f
    private var boxSum = 0.0
    private val releaseCoef = exp(-1.0 / (sampleRate * RELEASE_SECONDS)).toFloat()

    /** Count of non-finite inputs replaced by silence; tests assert it stays zero. */
    var nonFiniteHits = 0

    /** Frames the output lags the input. */
    val latencyFrames: Int get() = lookahead - 1

    init {
        released.fill(1f)
        target.fill(1f)
        boxSum = lookahead.toDouble()
    }

    private fun sanitize(x: Float): Float {
        if (x != x || x == Float.POSITIVE_INFINITY || x == Float.NEGATIVE_INFINITY) {
            nonFiniteHits++
            return 0f
        }
        return x
    }

    /** Limits one frame of a two-channel limiter; the delayed, limited frame lands in [out] (0 left, 1 right). */
    fun process(l: Float, r: Float, out: FloatArray) {
        val inL = sanitize(l)
        val inR = sanitize(r)
        val g = advance(max(abs(inL), abs(inR)))
        val at = pos * channels
        val oldest = ((pos + 1) % lookahead) * channels
        delay[at] = inL
        delay[at + 1] = inR
        out[0] = clampUnit(delay[oldest] * g)
        out[1] = clampUnit(delay[oldest + 1] * g)
        pos = (pos + 1) % lookahead
    }

    /**
     * Limits the frame of [channels] samples at [input]`[inOffset]`; the delayed, limited frame lands in [out] from
     * [outOffset]. For two channels it is the same arithmetic as [process].
     */
    fun processFrame(input: FloatArray, inOffset: Int, out: FloatArray, outOffset: Int) {
        val at = pos * channels
        var peak = 0f
        for (c in 0 until channels) {
            val x = sanitize(input[inOffset + c])
            delay[at + c] = x
            peak = max(peak, abs(x))
        }
        val g = advance(peak)
        val oldest = ((pos + 1) % lookahead) * channels
        for (c in 0 until channels) out[outOffset + c] = clampUnit(delay[oldest + c] * g)
        pos = (pos + 1) % lookahead
    }

    /** Takes this frame's [peak] into the window and returns the gain for the frame leaving the delay. */
    private fun advance(peak: Float): Float {
        target[pos] = if (peak > THRESHOLD) THRESHOLD / peak else 1f
        var windowMin = 1f
        for (i in 0 until lookahead) windowMin = min(windowMin, target[i])

        // Instant attack, exponential release; never above the window minimum.
        releaseState = if (windowMin < releaseState) windowMin else windowMin + (releaseState - windowMin) * releaseCoef
        val gainNow = min(releaseState, windowMin)
        boxSum += gainNow.toDouble() - released[pos].toDouble()
        released[pos] = gainNow

        val next = (pos + 1) % lookahead
        // Recompute on wrap so billions of updates never drift the running sum.
        if (next == 0) {
            var sum = 0.0
            for (i in 0 until lookahead) sum += released[i].toDouble()
            boxSum = sum
        }
        // The frame at next is the oldest stored: written lookahead - 1 frames ago.
        return min(1f, (boxSum / lookahead).toFloat())
    }

    private fun clampUnit(x: Float): Float = if (x > 1f) {
        1f
    } else if (x < -1f) {
        -1f
    } else {
        x
    }

    companion object {
        /** About -1.9 dBFS, so the peaks between samples stay under -1 dBTP (docs/tools.md, Loudness). */
        const val THRESHOLD = 0.8f
        const val ATTACK_SECONDS = 0.002
        const val RELEASE_SECONDS = 0.05
    }
}
