package org.meshtastic.aether.visual

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/** World axes are the spatial frame's: x east, y up, north at -z. The sensor's are x east, y north, z up. */
class OrientationHoldTest {
    /** Phone lying flat, screen up, its top pointing north. */
    private val flat = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

    /** Phone upright in portrait, back camera facing north. */
    private val north = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)

    /** The same phone turned to face west, a quarter turn to the left. */
    private val west = floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f).times(north)

    private fun FloatArray.times(other: FloatArray) = FloatArray(9) { i ->
        val row = i / 3
        val col = i % 3
        (0 until 3).sumOf { k -> (this[row * 3 + k] * other[k * 3 + col]).toDouble() }.toFloat()
    }

    /** A camera at [at] whose -z looks along [ahead], with y up: world from camera, column-major. */
    private fun camera(ahead: FloatArray, at: FloatArray): FloatArray {
        val back = floatArrayOf(-ahead[0], -ahead[1], -ahead[2])
        // right = up x back
        val right = floatArrayOf(back[2], 0f, -back[0])
        return floatArrayOf(
            right[0], right[1], right[2], 0f,
            0f, 1f, 0f, 0f,
            back[0], back[1], back[2], 0f,
            at[0], at[1], at[2], 1f,
        )
    }

    private fun assertAxis(expected: FloatArray, m: FloatArray, column: Int, what: String) {
        for (i in 0 until 3) {
            val got = m.slice(column * 4 until column * 4 + 3)
            assertTrue(abs(expected[i] - got[i]) < 1e-5f, "$what: $got")
        }
    }

    @Test
    fun `before tracking the flat phone looks down with its top to the north`() {
        val out = FloatArray(16)
        OrientationHold().held(flat, 0, out)
        assertAxis(floatArrayOf(1f, 0f, 0f), out, 0, "right")
        assertAxis(floatArrayOf(0f, 0f, -1f), out, 1, "top")
        assertAxis(floatArrayOf(0f, 1f, 0f), out, 2, "back")
        assertAxis(floatArrayOf(0f, 0f, 0f), out, 3, "position")
    }

    @Test
    fun `a phone turned counter-clockwise shows its right edge at the top of the screen`() {
        val out = FloatArray(16)
        OrientationHold().held(flat, 1, out)
        assertAxis(floatArrayOf(1f, 0f, 0f), out, 1, "top")
        assertAxis(floatArrayOf(0f, 0f, 1f), out, 0, "right")
    }

    @Test
    fun `the reading of the last tracked frame gives back its camera`() {
        val hold = OrientationHold()
        val tracked = camera(floatArrayOf(0.6f, 0f, -0.8f), floatArrayOf(1f, 1.5f, -2f))
        hold.tracked(tracked, north, 3)
        val out = FloatArray(16)
        hold.held(north, 3, out)
        for (i in 0 until 16) assertTrue(abs(tracked[i] - out[i]) < 1e-5f, "element $i: ${out.toList()}")
    }

    @Test
    fun `turning left after tracking turns the held camera left and keeps its place`() {
        val hold = OrientationHold()
        // The host's world turns from the sensor's: the phone faces north by the sensor, east by tracking.
        hold.tracked(camera(floatArrayOf(1f, 0f, 0f), floatArrayOf(1f, 2f, 3f)), north, 0)
        val out = FloatArray(16)
        hold.held(west, 0, out)
        assertAxis(floatArrayOf(0f, 0f, 1f), out, 2, "back")
        assertAxis(floatArrayOf(0f, 1f, 0f), out, 1, "top")
        assertAxis(floatArrayOf(1f, 2f, 3f), out, 3, "position")
    }

    @Test
    fun `a reset forgets the tracked frames`() {
        val hold = OrientationHold()
        hold.tracked(camera(floatArrayOf(1f, 0f, 0f), floatArrayOf(1f, 2f, 3f)), north, 0)
        hold.reset()
        val out = FloatArray(16)
        hold.held(north, 0, out)
        assertAxis(floatArrayOf(0f, 0f, 1f), out, 2, "back")
        assertAxis(floatArrayOf(0f, 0f, 0f), out, 3, "position")
    }
}
