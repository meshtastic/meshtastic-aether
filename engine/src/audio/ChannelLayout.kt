package org.meshtastic.aether.audio

import kotlin.math.sqrt

/** One loudspeaker: its WAVE_FORMAT_EXTENSIBLE mask bit and its azimuth in degrees clockwise from front, or null. */
class Speaker(val name: String, val maskBit: Int, val azimuthDegrees: Double?) {
    /** True for the low-frequency effects channel, which takes a low-passed send and no placed voices. */
    val isLfe: Boolean get() = azimuthDegrees == null
}

private val FL = Speaker("FL", 0x1, -30.0)
private val FR = Speaker("FR", 0x2, 30.0)
private val FC = Speaker("FC", 0x4, 0.0)
private val LFE = Speaker("LFE", 0x8, null)
private val BL = Speaker("BL", 0x10, -150.0)
private val BR = Speaker("BR", 0x20, 150.0)
private val SL = Speaker("SL", 0x200, -110.0)
private val SR = Speaker("SR", 0x400, 110.0)
private val SL71 = Speaker("SL", 0x200, -90.0)
private val SR71 = Speaker("SR", 0x400, 90.0)

/** -3 dB, the ITU-R BS.775 fold-down weight for the center and surround channels. */
private val MINUS_3_DB = (1.0 / sqrt(2.0)).toFloat()

/**
 * The speaker layouts the renderer writes, interleaved in WAVE_FORMAT_EXTENSIBLE order (the order of the mask bits),
 * which is also the order Android's channel masks and most receivers take. Azimuths follow ITU-R BS.775 for 5.1 (the
 * surrounds at 110 degrees) and Dolby's 7.1 placement (sides at 90, rears at 150).
 */
enum class ChannelLayout(val label: String, val speakers: List<Speaker>) {
    Stereo("2.0", listOf(FL, FR)),
    Surround51("5.1", listOf(FL, FR, FC, LFE, SL, SR)),
    Surround71("7.1", listOf(FL, FR, FC, LFE, BL, BR, SL71, SR71)),
    ;

    /** Interleaved samples per frame. */
    val channels: Int get() = speakers.size

    /** The WAVE_FORMAT_EXTENSIBLE `dwChannelMask`: every speaker's bit. */
    val channelMask: Int = speakers.fold(0) { mask, s -> mask or s.maskBit }

    /** Index of the LFE channel, or -1 when the layout has none. */
    val lfeIndex: Int = speakers.indexOfFirst { it.isLfe }

    /**
     * The ITU-R BS.775 fold-down to stereo, `[channel * 2 + side]`: front left and right pass at unity, the center and
     * each surround or rear at -3 dB to its own side, and the LFE is dropped.
     */
    val stereoFoldDown: FloatArray = FloatArray(channels * 2).also { m ->
        for ((i, s) in speakers.withIndex()) {
            val az = s.azimuthDegrees ?: continue
            when {
                s === FL -> m[i * 2] = 1f

                s === FR -> m[i * 2 + 1] = 1f

                az == 0.0 -> {
                    m[i * 2] = MINUS_3_DB
                    m[i * 2 + 1] = MINUS_3_DB
                }

                az < 0.0 -> m[i * 2] = MINUS_3_DB

                else -> m[i * 2 + 1] = MINUS_3_DB
            }
        }
    }

    companion object {
        /** The layout a `--channels` value names (`2.0`, `5.1`, `7.1`, also `2`, `6` and `8`), or null. */
        fun parse(text: String): ChannelLayout? = when (text.trim().lowercase()) {
            "2", "2.0", "stereo" -> Stereo
            "6", "5.1" -> Surround51
            "8", "7.1" -> Surround71
            else -> null
        }
    }
}

/**
 * [requested] when the device takes it at [rate], else stereo: the line is asked, never assumed. A system mixer
 * (PipeWire, PulseAudio, Core Audio, Android's) may accept six or eight channels for a stereo device and fold them down
 * itself, so each platform asks about the device rather than the mixer where it can.
 */
internal fun negotiateLayout(requested: ChannelLayout, rate: Int, supports: (Int, Int) -> Boolean): ChannelLayout =
    if (requested != ChannelLayout.Stereo && supports(rate, requested.channels)) requested else ChannelLayout.Stereo
