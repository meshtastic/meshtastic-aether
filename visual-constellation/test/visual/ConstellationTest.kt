package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

private const val SPRITE_ALPHA = 7

class ConstellationTest {
    private val sr = 1000
    private val light = SceneLight(0xFF000000.toInt(), 0xFF000010.toInt(), 0, -1, -1, -1, dimFloor = 1.0)

    private fun scene(vararg places: Pair<Long, GeoPoint?>): SceneModel {
        val s = SceneModel(sr, ConstellationVisual)
        s.origin = GeoPoint(0.0, 0.0)
        for ((n, p) in places) s.onEvent(MeshEvent.NodeSeen(n, null, p, true, 0), 0)
        s.update(0)
        return s
    }

    private fun star(s: SceneModel, node: Long) = s.orb(node)!!.visualState(ConstellationVisual) as Star

    @Test
    fun `a star stands at its node's true bearing and nearer nodes stand nearer the centre`() {
        val s = scene(
            1L to GeoPoint(0.01, 0.0),
            2L to GeoPoint(0.0, 0.05),
            3L to GeoPoint(-0.5, 0.0),
            4L to null,
        )
        assertTrue(star(s, 1).y < 0 && kotlin.math.abs(star(s, 1).x) < 1e-9, "north is up")
        assertTrue(star(s, 2).x > 0 && kotlin.math.abs(star(s, 2).y) < 1e-9, "east is right")
        assertTrue(star(s, 3).y > 0, "south is down")
        val near = hypot(star(s, 1).x, star(s, 1).y)
        val far = hypot(star(s, 3).x, star(s, 3).y)
        assertTrue(near < far, "$near < $far")
        assertTrue(far <= 0.9, "the farthest placed star stays inside the rim: $far")
        assertTrue(hypot(star(s, 4).x, star(s, 4).y) > 0.9, "a node with no place stands on the rim")
    }

    @Test
    fun `each star draws a halo and a core in both views and a packet sends a ring`() {
        val s = scene(*Array(30) { (it + 1L) to GeoPoint(it * 0.001, it * 0.002) })
        s.onEvent(MeshEvent.PacketHeard(5, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(sr / 2L)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.5, 800f, 480f, 2f, flat)
        assertEquals(60, flat.spriteCount)
        assertTrue(flat.ringCount >= 2, "the anchor and at least one packet ring: ${flat.ringCount}")
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.5, spatial)
        assertEquals(60, spatial.spriteCount)
        for (i in 0 until spatial.spriteCount) {
            val y = spatial.sprites[i * DisplayList.SPRITE_STRIDE + 1]
            assertTrue(y > SpatialLayout.EYE_METERS - 0.5, "a star hangs at or above eye height: $y")
        }
    }

    @Test
    fun `the sky follows the brightness level and draws nothing at zero gain`() {
        val s = scene(1L to GeoPoint(0.01, 0.0))
        val out = DisplayList()
        FlatScene().emit(s, light, 0.0, 100f, 100f, 1f, out)
        assertEquals(light.backgroundTop, out.top)
        FlatScene().emit(s, light.copy(gain = 0.0), 0.0, 100f, 100f, 1f, out)
        for (i in 0 until out.spriteCount) assertEquals(0f, out.sprites[i * DisplayList.SPRITE_STRIDE + SPRITE_ALPHA])
    }

    /** Milliseconds a frame for [count] stars on a 1920 x 1080 view, after a few frames to warm up. */
    private fun msPerFrame(count: Int): Double {
        val s = scene(*Array(count) { (it + 1L) to GeoPoint((it % 50) * 0.003, (it / 50) * 0.003) })
        val view = FlatScene()
        val out = DisplayList()
        repeat(5) { view.emit(s, light, it.toDouble(), 1920f, 1080f, 2f, out) }
        val start = TimeSource.Monotonic.markNow()
        repeat(20) { view.emit(s, light, it.toDouble(), 1920f, 1080f, 2f, out) }
        assertEquals(count * 2, out.spriteCount)
        return start.elapsedNow().inWholeMicroseconds / 20.0 / 1000
    }

    @Test
    fun `two thousand stars fill a frame without walking every pair`() {
        val perFrame = msPerFrame(2000)
        // Under 1 ms on a desktop JVM and about 10 ms under CI's coverage agent. Wasm and iOS simulator test builds are
        // unoptimized and run on shared runners, so an absolute bound there only measures the runner. Where the frame
        // misses the bound, the test compares it with a quarter of the stars instead. Walking every pair makes four
        // times the stars cost sixteen times as much; a frame that grows with the stars costs about four times as much.
        if (perFrame >= 50.0) {
            val quarter = msPerFrame(500)
            assertTrue(perFrame < quarter * 8, "$perFrame ms a frame for 2000 stars, $quarter ms for 500")
        }
        println("Constellation 2000 stars: $perFrame ms a frame")
    }

    @Test
    fun `constellation is a finished visual the picker offers`() {
        assertFalse(ConstellationVisual.experimental)
        assertEquals("constellation", ConstellationVisual.id)
    }
}
