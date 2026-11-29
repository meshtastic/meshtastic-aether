package org.meshtastic.aether.audio

import kotlin.math.roundToLong

/**
 * Places fixed-size chunks back to back on a clock in seconds (Web Audio's `currentTime`).
 * A chunk that would start before `now + margin` is moved up to it, so a stall never leaves
 * catch-up chunks overlapping, and the skipped time is excluded from [playedFrames].
 */
class ChunkScheduler(
    private val sampleRate: Int,
    private val chunkFrames: Int,
    private val marginSeconds: Double = 0.02,
) {
    private var nextStart = 0.0
    private var epochStart = 0.0
    private var epochFrames = 0L
    private var priorFrames = 0L

    fun begin(now: Double) {
        epochStart = now + marginSeconds
        nextStart = epochStart
        epochFrames = 0L
        priorFrames = 0L
    }

    fun needsChunk(now: Double, aheadSeconds: Double): Boolean = nextStart < now + aheadSeconds

    /** Returns the start time for the next chunk and advances the schedule past it. */
    fun claim(now: Double): Double {
        val earliest = now + marginSeconds
        if (nextStart < earliest) {
            priorFrames += epochFrames
            epochStart = earliest
            epochFrames = 0L
            nextStart = earliest
        }
        val start = nextStart
        epochFrames += chunkFrames
        nextStart = epochStart + epochFrames.toDouble() / sampleRate
        return start
    }

    /** Frames of scheduled audio that have actually played by [now]; silent gaps are not counted. */
    fun playedFrames(now: Double): Long {
        val inEpoch = ((now - epochStart) * sampleRate).roundToLong().coerceIn(0L, epochFrames)
        return priorFrames + inEpoch
    }
}
