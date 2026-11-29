package org.meshtastic.aether.audio

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Expected masks and orders come from Microsoft's WAVE_FORMAT_EXTENSIBLE speaker bits and ITU-R BS.775. */
class ChannelLayoutTest {
    // Regression: a channel out of mask-bit order plays from the wrong speaker on every receiver.
    @Test
    fun `channels run in WAVE_FORMAT_EXTENSIBLE mask order`() {
        for (layout in ChannelLayout.entries) {
            val bits = layout.speakers.map { it.maskBit }
            assertEquals(bits.sorted(), bits, layout.label)
        }
        assertEquals(listOf("FL", "FR", "FC", "LFE", "SL", "SR"), ChannelLayout.Surround51.speakers.map { it.name })
        assertEquals(
            listOf("FL", "FR", "FC", "LFE", "BL", "BR", "SL", "SR"),
            ChannelLayout.Surround71.speakers.map { it.name },
        )
    }

    @Test
    fun `channel masks are the standard speaker sets`() {
        assertEquals(0x3, ChannelLayout.Stereo.channelMask)
        assertEquals(0x60F, ChannelLayout.Surround51.channelMask)
        assertEquals(0x63F, ChannelLayout.Surround71.channelMask)
        assertEquals(2, ChannelLayout.Stereo.channels)
        assertEquals(6, ChannelLayout.Surround51.channels)
        assertEquals(8, ChannelLayout.Surround71.channels)
    }

    @Test
    fun `the LFE is the fourth channel of a surround layout and absent from stereo`() {
        assertEquals(-1, ChannelLayout.Stereo.lfeIndex)
        assertEquals(3, ChannelLayout.Surround51.lfeIndex)
        assertEquals(3, ChannelLayout.Surround71.lfeIndex)
    }

    // Regression: a fold-down that feeds the center to one side or keeps the LFE shifts and muddies a stereo player.
    @Test
    fun `the stereo fold-down follows ITU-R BS-775`() {
        val k = (1 / sqrt(2.0)).toFloat()
        val m = ChannelLayout.Surround51.stereoFoldDown
        val expected = floatArrayOf(1f, 0f, 0f, 1f, k, k, 0f, 0f, k, 0f, 0f, k)
        for (i in expected.indices) assertEquals(expected[i], m[i], 1e-6f, "entry $i")
        val m71 = ChannelLayout.Surround71.stereoFoldDown
        for (c in 4 until 8) {
            val left = ChannelLayout.Surround71.speakers[c].azimuthDegrees!! < 0
            assertEquals(if (left) k else 0f, m71[c * 2], 1e-6f)
            assertEquals(if (left) 0f else k, m71[c * 2 + 1], 1e-6f)
        }
    }

    @Test
    fun `channel flags parse by label or count`() {
        assertEquals(ChannelLayout.Surround51, ChannelLayout.parse("5.1"))
        assertEquals(ChannelLayout.Surround71, ChannelLayout.parse(" 8 "))
        assertEquals(ChannelLayout.Stereo, ChannelLayout.parse("2.0"))
        assertNull(ChannelLayout.parse("4.0"))
    }
}
