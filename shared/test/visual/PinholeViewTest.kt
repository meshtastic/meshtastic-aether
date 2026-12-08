package org.meshtastic.aether.visual

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The review render's headset eye: a 90 degree pinhole on the anchor at eye height,
 * x right and y down on the picture.
 */
class PinholeViewTest {
    private val eye = SpatialLayout.EYE_METERS.toFloat()
    private val red = -0x10000

    private fun frame(vararg sprites: FloatArray): SpatialFrame = SpatialFrame().also { f ->
        for (s in sprites) f.list.sprite(s[0], s[1], s[2], s[3], red, s[4], crisp = s[5] != 0f)
    }

    /** x, y, z, radius, alpha, crisp. */
    private fun sprite(x: Float, y: Float, z: Float, radius: Float = 0.05f, alpha: Float = 1f) =
        floatArrayOf(x, y, z, radius, alpha, 1f)

    /** The same sprite drawn soft instead of crisp. */
    private fun soft(sprite: FloatArray): FloatArray = sprite.also { it[5] = 0f }

    private fun look(f: SpatialFrame, yaw: Double = 0.0): PinholeView =
        PinholeView(WIDTH, HEIGHT).also { it.look(f, SpatialMesh(8, 0), yaw) }

    /** The middle of the first triangle's first vertex, which is a fan's centre. */
    private fun centre(v: PinholeView): Pair<Float, Float> = v.positions[0] to v.positions[1]

    @Test
    fun `a sprite due north at eye height is in the middle of the picture`() {
        val (x, y) = centre(look(frame(sprite(0f, eye, -3f))))
        assertEquals(WIDTH / 2f, x, 1e-3f)
        assertEquals(HEIGHT / 2f, y, 1e-3f)
    }

    @Test
    fun `at 90 degrees a point as far right as it is ahead sits on the right edge and one above sits higher`() {
        val (x, _) = centre(look(frame(sprite(2f, eye, -2f))))
        assertEquals(WIDTH.toFloat(), x, 1e-2f)
        val (_, y) = centre(look(frame(sprite(0f, eye + 1f, -2f))))
        assertEquals(HEIGHT / 2f - WIDTH / 2f / 2f, y, 1e-2f)
    }

    @Test
    fun `turning to yaw minus 90 faces east`() {
        val (x, y) = centre(look(frame(sprite(3f, eye, 0f)), yaw = -90.0))
        assertEquals(WIDTH / 2f, x, 1e-2f)
        assertEquals(HEIGHT / 2f, y, 1e-2f)
        val northEast = look(frame(sprite(3f, eye, -1f)), yaw = -90.0)
        assertTrue(northEast.vertexCount > 0, "a sprite ahead and to the north drew nothing")
        val (left, _) = centre(northEast)
        assertTrue(left < WIDTH / 2f, "north is on the left when facing east: $left")
    }

    @Test
    fun `a sprite behind the viewer draws nothing`() {
        assertEquals(0, look(frame(sprite(0f, eye, 3f))).vertexCount)
    }

    @Test
    fun `a halo beside the viewer that reaches behind them is cut at the near plane and still draws`() {
        // Facing the eye from the right, its disc stands across the viewer's line of sight, from ahead to behind.
        val v = look(frame(soft(sprite(1.5f, eye, 0f, radius = 2f))))
        assertTrue(v.vertexCount > 0, "the halo around the eye vanished")
        assertEquals(0, v.vertexCount % 3)
        for (i in 0 until v.vertexCount * 2) assertTrue(v.positions[i].isFinite(), "vertex coordinate $i")
    }

    @Test
    fun `colors are opaque and carry the premultiplied color for a plus blend`() {
        val v = look(frame(sprite(0f, eye, -3f, alpha = 0.5f)))
        val c = v.colors[0]
        assertEquals(0xFF, c ushr 24, "opaque")
        assertTrue(abs(((c shr 16) and 0xFF) - 128) <= 1, "half-strength red ${(c shr 16) and 0xFF}")
        assertEquals(0, (c shr 8) and 0xFF)
        assertEquals(0, c and 0xFF)
    }

    @Test
    fun `vertices left over from a fuller frame have no area and no color`() {
        val v = PinholeView(WIDTH, HEIGHT)
        val mesh = SpatialMesh(8, 0)
        v.look(frame(sprite(0f, eye, -3f), sprite(1f, eye, -3f)), mesh, 0.0)
        v.look(frame(sprite(0f, eye, -3f)), mesh, 0.0)
        assertEquals(3 * SpatialMesh.FAN_SEGMENTS, v.vertexCount)
        for (i in v.vertexCount until v.colors.size) assertEquals(0, v.colors[i], "color $i")
        for (i in v.vertexCount * 2 until v.positions.size) assertEquals(0f, v.positions[i], "position $i")
    }

    private companion object {
        const val WIDTH = 800
        const val HEIGHT = 600
    }
}
