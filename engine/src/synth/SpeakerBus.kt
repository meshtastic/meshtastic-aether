package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The dry mix of a synth as one bus per speaker of [layout], plus the routing that turns a synth's stereo beds (pads,
 * noise, the reverb) into the speakers beyond the front pair.
 *
 * In stereo a synth computes its front pair exactly as it always has, from [dry] channels 0 and 1, so stereo is the
 * same arithmetic as before the bus existed. In surround [surround] writes every channel of the frame:
 * - placed voices from their [dry] bus, written by [addPlaced] with [SpeakerPanner]'s gains (constant power, so a
 *   voice is as loud as in stereo wherever it sits);
 * - the stereo bed (pads, chorus, noise) a little under unity at the front and the rest of its power in the
 *   surrounds, crossed over (the left bed into the right surround) so the room fills without a phantom image in the
 *   middle;
 * - the reverb's front pair at the front, its rear pair (see [Reverb.rear]) at the rear, and on 7.1 an equal blend of
 *   the two at the sides, each share scaled so the reverb's total power matches stereo's;
 * - the LFE as a 120 Hz Linkwitz-Riley low-pass of the frame's sum at [LFE_SEND]; the mains stay full range, so a
 *   system without a subwoofer loses nothing.
 *
 * The center takes only placed voices: the bed and the reverb stay off it, so it never anchors the room to a point.
 * Allocates nothing after construction.
 */
class SpeakerBus(sampleRate: Int, val layout: ChannelLayout, maxChunk: Int) {
    val channels: Int = layout.channels

    /** One dry bus per channel, [maxChunk] samples each; the LFE's stays silent. */
    val dry: Array<FloatArray> = Array(channels) { FloatArray(maxChunk) }

    /** True when the layout has speakers beyond the front pair, so [surround] has work to do. */
    val isSurround: Boolean = channels > 2

    private val lfe = layout.lfeIndex

    // Each channel's weight for the left and right of the bed, the front reverb and the rear reverb.
    private val bedL = FloatArray(channels)
    private val bedR = FloatArray(channels)
    private val frontL = FloatArray(channels)
    private val frontR = FloatArray(channels)
    private val rearL = FloatArray(channels)
    private val rearR = FloatArray(channels)

    private val lfe1 = Svf()
    private val lfe2 = Svf()

    init {
        val surrounds = layout.speakers.mapNotNull { it.azimuthDegrees }.count { abs(it) > FRONT_DEGREES }
        val bedSurround = sqrt((1f - BED_FRONT_GAIN * BED_FRONT_GAIN) / maxOf(1, surrounds / SIDES))
        // With more than one surround a side, the nearer pair are sides and take a blend of both reverb pairs.
        val sides = surrounds > SIDES
        val wet = if (sides) WET_SHARE_WITH_SIDES else WET_SHARE
        for ((c, s) in layout.speakers.withIndex()) {
            val az = s.azimuthDegrees ?: continue
            val left = az < 0.0
            val mag = abs(az)
            when {
                mag == 0.0 -> Unit

                mag <= FRONT_DEGREES -> {
                    (if (left) bedL else bedR)[c] = BED_FRONT_GAIN
                    (if (left) frontL else frontR)[c] = wet
                }

                else -> {
                    (if (left) bedR else bedL)[c] = bedSurround
                    if (sides && mag < REAR_DEGREES) {
                        (if (left) frontL else frontR)[c] = wet * HALF_POWER
                        (if (left) rearL else rearR)[c] = wet * HALF_POWER
                    } else {
                        (if (left) rearL else rearR)[c] = wet
                    }
                }
            }
        }
        val f = (LFE_HZ / sampleRate).toFloat()
        lfe1.setFq(f, BUTTERWORTH_Q)
        lfe2.setFq(f, BUTTERWORTH_Q)
    }

    /** Silences the first [n] samples of every dry bus. */
    fun clear(n: Int) {
        for (bus in dry) bus.fill(0f, 0, n)
    }

    /**
     * Adds [n] samples of [mono] to every channel of [into] (the [dry] buses unless a synth keeps its own set, such as
     * voices it ducks) at that channel's share of [gains] times [g]. For stereo this is the same arithmetic as the
     * synths' pan: the gain is formed first, then each sample multiplied by it.
     */
    fun addPlaced(mono: FloatArray, n: Int, gains: FloatArray, g: Float, into: Array<FloatArray> = dry) {
        for (c in 0 until channels) {
            val gc = gains[c] * g
            if (gc == 0f) continue
            val bus = into[c]
            for (i in 0 until n) bus[i] += mono[i] * gc
        }
    }

    /**
     * Writes every channel of [frame] for sample [i]: each channel's placed voices and the stereo [beds] (the bed, the
     * front reverb pair and the rear one), all times [gain]; then the LFE from the frame's sum. Does nothing for
     * stereo, where the synth writes the front pair itself.
     */
    fun surround(i: Int, frame: FloatArray, beds: Beds, gain: Float) {
        if (!isSurround) return
        var sum = 0f
        for (c in 0 until channels) {
            if (c == lfe) continue
            val x = dry[c][i] + bedL[c] * beds.bedLeft + bedR[c] * beds.bedRight + frontL[c] * beds.wetLeft +
                frontR[c] * beds.wetRight + rearL[c] * beds.rearLeft + rearR[c] * beds.rearRight
            frame[c] = x * gain
            sum += frame[c]
        }
        if (lfe >= 0) frame[lfe] = lfe2.lowPass(lfe1.lowPass(sum)) * LFE_SEND
    }

    /** One sample of each stereo bed, reused without allocating: a synth sets them before each [surround] call. */
    class Beds {
        var bedLeft = 0f
        var bedRight = 0f
        var wetLeft = 0f
        var wetRight = 0f
        var rearLeft = 0f
        var rearRight = 0f
    }

    companion object {
        /** Speakers within this many degrees of front are the front pair. */
        private const val FRONT_DEGREES = 45.0

        /** Surrounds nearer the side than this many degrees from front are sides, which take a blend of reverbs. */
        private const val REAR_DEGREES = 120.0

        private const val SIDES = 2

        /** Each reverb pair's share, so two (front, rear) or three (front, sides, rear) sum to stereo's power. */
        private val WET_SHARE = (1.0 / kotlin.math.sqrt(2.0)).toFloat()
        private val WET_SHARE_WITH_SIDES = (1.0 / kotlin.math.sqrt(3.0)).toFloat()

        /** -3 dB: two uncorrelated halves of one share. */
        private val HALF_POWER = (1.0 / kotlin.math.sqrt(2.0)).toFloat()

        /** The bed at the front in surround: -1 dB, so the rest of its power fills the surrounds. */
        const val BED_FRONT_GAIN = 0.8912509f

        /** The LFE's crossover, the top of the band most bass-managed systems hand a subwoofer. */
        const val LFE_HZ = 120.0
        private const val BUTTERWORTH_Q = 0.70710677f

        /**
         * The LFE send: -10 dB, since a receiver plays the LFE 10 dB hotter than the mains (ITU-R BS.775's in-band
         * gain), which puts the low end back at the level the mains carry.
         */
        const val LFE_SEND = 0.31622776f
    }
}
