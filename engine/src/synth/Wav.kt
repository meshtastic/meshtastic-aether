package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout

private const val BITS_PER_SAMPLE = 16
private const val BYTES_PER_SAMPLE = BITS_PER_SAMPLE / Byte.SIZE_BITS

/** The `fmt ` chunk's body: format, channels, rate, byte rate, block align and bits. */
private const val FMT_CHUNK_BYTES = 16
private const val FORMAT_PCM = 1

/** WAVE_FORMAT_EXTENSIBLE: the plain body plus cbSize, valid bits, the channel mask and the 16-byte subformat GUID. */
private const val FORMAT_EXTENSIBLE = 0xFFFE
private const val EXTENSION_BYTES = 22
private const val FMT_EXTENSIBLE_BYTES = FMT_CHUNK_BYTES + 2 + EXTENSION_BYTES

/** KSDATAFORMAT_SUBTYPE_PCM, 00000001-0000-0010-8000-00AA00389B71, as it is laid out on disk. */
private val SUBTYPE_PCM = intArrayOf(
    0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x10, 0x00, 0x80, 0x00, 0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71,
)

/** The RIFF chunk's size counts everything after its own 8-byte header. */
private const val RIFF_HEADER_BYTES = 8

/** The `fmt ` and `data` chunk headers: tag and size. */
private const val CHUNK_HEADER_BYTES = 8
private const val WAVE_TAG_BYTES = 4
private const val PCM_FULL_SCALE = 32767f

/**
 * Bytes of the header [wavHeader] writes for [layout]: 44 for stereo's plain PCM header, 68 for a surround layout's
 * WAVE_FORMAT_EXTENSIBLE one.
 */
fun wavHeaderBytes(layout: ChannelLayout = ChannelLayout.Stereo): Int =
    RIFF_HEADER_BYTES + WAVE_TAG_BYTES + CHUNK_HEADER_BYTES + fmtBytes(layout) + CHUNK_HEADER_BYTES

private fun fmtBytes(layout: ChannelLayout) =
    if (layout == ChannelLayout.Stereo) FMT_CHUNK_BYTES else FMT_EXTENSIBLE_BYTES

/**
 * A 16-bit PCM WAV header for [dataBytes] of [layout]'s interleaved frames. Stereo keeps the plain PCM header every
 * player reads; more channels need WAVE_FORMAT_EXTENSIBLE, whose channel mask tells a player which speaker each
 * channel feeds (without it, players guess, and many fold six channels down wrongly).
 */
fun wavHeader(dataBytes: Int, sampleRate: Int, layout: ChannelLayout = ChannelLayout.Stereo): ByteArray {
    val out = ByteArray(wavHeaderBytes(layout))
    writeHeader(out, dataBytes, sampleRate, layout)
    return out
}

private fun writeHeader(out: ByteArray, dataBytes: Int, sampleRate: Int, layout: ChannelLayout) {
    var p = 0

    fun ascii(s: String) {
        for (c in s) out[p++] = c.code.toByte()
    }

    fun u16(v: Int) {
        out[p++] = v.toByte()
        out[p++] = (v ushr Byte.SIZE_BITS).toByte()
    }

    fun u32(v: Int) {
        u16(v)
        u16(v ushr Short.SIZE_BITS)
    }

    val blockAlign = layout.channels * BYTES_PER_SAMPLE
    val extensible = layout != ChannelLayout.Stereo
    ascii("RIFF")
    u32(wavHeaderBytes(layout) - RIFF_HEADER_BYTES + dataBytes)
    ascii("WAVE")
    ascii("fmt ")
    u32(fmtBytes(layout))
    u16(if (extensible) FORMAT_EXTENSIBLE else FORMAT_PCM)
    u16(layout.channels)
    u32(sampleRate)
    u32(sampleRate * blockAlign)
    u16(blockAlign)
    u16(BITS_PER_SAMPLE)
    if (extensible) {
        u16(EXTENSION_BYTES)
        u16(BITS_PER_SAMPLE)
        u32(layout.channelMask)
        for (b in SUBTYPE_PCM) out[p++] = b.toByte()
    }
    ascii("data")
    u32(dataBytes)
}

/**
 * Encodes interleaved [samples] of [layout] (left, right, left, ... for stereo) as a 16-bit PCM WAV; a trailing
 * partial frame is dropped.
 */
fun wavBytes(samples: FloatArray, sampleRate: Int, layout: ChannelLayout = ChannelLayout.Stereo): ByteArray {
    val channels = layout.channels
    val frames = samples.size / channels
    val dataBytes = frames * channels * BYTES_PER_SAMPLE
    val headerBytes = wavHeaderBytes(layout)
    val out = ByteArray(headerBytes + dataBytes)
    writeHeader(out, dataBytes, sampleRate, layout)
    var p = headerBytes
    for (i in 0 until frames * channels) {
        val x = samples[i]
        val clamped = if (x > 1f) {
            1f
        } else if (x < -1f) {
            -1f
        } else if (x != x) {
            0f
        } else {
            x
        }
        val v = kotlin.math.round(clamped * PCM_FULL_SCALE).toInt()
        out[p++] = v.toByte()
        out[p++] = (v ushr Byte.SIZE_BITS).toByte()
    }
    return out
}
