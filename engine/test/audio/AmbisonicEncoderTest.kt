package org.meshtastic.aether.audio

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

class AmbisonicEncoderTest {
    private val layout = ChannelLayout.Surround71
    private val half = (1.0 / sqrt(2.0)).toFloat()

    private fun encodeOne(name: String, encoder: AmbisonicEncoder = AmbisonicEncoder(layout)): FloatArray {
        val input = FloatArray(layout.channels)
        input[layout.speakers.indexOfFirst { it.name == name }] = 1f
        return FloatArray(AmbisonicEncoder.CHANNELS).also { encoder.encode(input, it, 1) }
    }

    private fun assertField(expected: List<Float>, actual: FloatArray) {
        for (i in expected.indices) assertEquals(expected[i], actual[i], 1e-6f, "component $i of ${actual.toList()}")
    }

    @Test
    fun `the center speaker lands straight ahead in W and X`() {
        assertField(listOf(half, 0f, 0f, half), encodeOne("FC"))
    }

    // Regression guard: ambisonic Y is positive to the left, the layout's azimuth positive to the right.
    @Test
    fun `a side speaker lands on its own side of Y`() {
        assertField(listOf(half, -half, 0f, 0f), encodeOne("SR"))
        assertField(listOf(half, half, 0f, 0f), encodeOne("SL"))
    }

    @Test
    fun `the LFE is dropped`() {
        assertField(listOf(0f, 0f, 0f, 0f), encodeOne("LFE"))
    }

    @Test
    fun `a quarter turn of yaw moves the front to the left`() {
        val encoder = AmbisonicEncoder(layout).apply { yaw = PI / 2 }
        assertField(listOf(half, half, 0f, 0f), encodeOne("FC", encoder))
    }

    @Test
    fun `every frame of a block is encoded in order`() {
        val encoder = AmbisonicEncoder(ChannelLayout.Surround51)
        val input = FloatArray(2 * 6).also {
            it[2] = 1f
            it[6 + 2] = 0.5f
        }
        val out = FloatArray(2 * AmbisonicEncoder.CHANNELS)
        encoder.encode(input, out, 2)
        assertEquals(half, out[0], 1e-6f)
        assertEquals(half / 2, out[4], 1e-6f)
        assertEquals(half / 2, out[7], 1e-6f)
    }
}
