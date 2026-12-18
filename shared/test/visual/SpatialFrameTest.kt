package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.Brightness
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The axes are the ones WebXR, ARKit and ARCore share: x right, y up and -z ahead, with the floor at y 0. */
class SpatialFrameTest {
    private val sr = 48_000
    private val origin = GeoPoint(45.0, -93.0)
    private val self = 1L
    private val stride = SpatialFrame.SPRITE_STRIDE

    private fun scene() = SceneModel(sr).also { it.onEvent(MeshEvent.Self(self, null, origin, 0), 0) }

    private fun at(distanceMeters: Double, bearingDeg: Double): GeoPoint {
        val b = bearingDeg * PI / 180.0
        val dLat = distanceMeters * cos(b) / 111_320.0
        val dLon = distanceMeters * sin(b) / (111_320.0 * cos(origin.lat * PI / 180.0))
        return GeoPoint(origin.lat + dLat, origin.lon + dLon)
    }

    private fun seen(node: Long, p: GeoPoint?) = MeshEvent.NodeSeen(node, null, p, true, 0)

    private fun frame(scene: SceneModel, playbackFrame: Long = 0): SpatialFrame {
        scene.update(playbackFrame)
        return SpatialFrame().also {
            it.fill(
                scene,
                Brightness.light(Brightness.DEFAULT),
                playbackFrame.toDouble() / sr,
            )
        }
    }

    @Test
    fun `a node due north is straight ahead and a node due east is to the right`() {
        val north = scene().also { it.onEvent(seen(2, at(1000.0, 0.0)), 0) }
        val east = scene().also { it.onEvent(seen(2, at(1000.0, 90.0)), 0) }
        val n = frame(north).sprites
        val e = frame(east).sprites
        assertTrue(n[2] < -1f && abs(n[0]) < 0.3f, "north at x ${n[0]} z ${n[2]}")
        assertTrue(e[0] > 1f && abs(e[2]) < 0.3f, "east at x ${e[0]} z ${e[2]}")
    }

    @Test
    fun `a node at our own position stays out of the viewers head`() {
        val s = scene().also { it.onEvent(seen(2, origin), 0) }
        val f = frame(s)
        assertEquals(2, f.spriteCount)
        val away = hypot(f.sprites[0], f.sprites[2])
        assertTrue(away >= 1.0f, "an orb $away m from the viewer")
    }

    @Test
    fun `turning the frame by the facing yaw puts north where the viewer looks`() {
        // A +y turn by t degrees takes north (0, -1) in x, z to (-sin t, -cos t).
        for ((fx, fz) in listOf(0f to -1f, -1f to 0f, 1f to 0f, 0f to 1f, 0.6f to -0.8f)) {
            val t = SpatialLayout.facingYawDegrees(fx, fz) * PI / 180.0
            assertEquals(fx.toDouble(), -sin(t), 1e-6, "x facing $fx, $fz")
            assertEquals(fz.toDouble(), -cos(t), 1e-6, "z facing $fx, $fz")
        }
    }

    @Test
    fun `a point pushed far below the plane stops above the floor`() {
        val out = FloatArray(3)
        SpatialLayout.place(0.5, 0.0, 3.0, 1.0, out)
        assertEquals(SpatialLayout.MIN_HEIGHT_METERS.toFloat(), out[1])
    }

    @Test
    fun `the anchor ring lies on the floor around the viewer`() {
        val f = frame(scene())
        assertEquals(2 * SpatialLayout.RING_SEGMENTS, f.lineVertexCount)
        for (i in 0 until f.lineVertexCount) {
            val at = i * SpatialFrame.LINE_STRIDE
            val r = hypot(f.lines[at], f.lines[at + 2])
            assertEquals(0f, f.lines[at + 1], "vertex $i is off the floor")
            assertTrue(r >= 0.26f && r <= 0.34f, "vertex $i is $r m from the viewer")
        }
    }

    @Test
    fun `the anchor ring takes the connected nodes color as the flat scene does`() {
        val light = Brightness.light(Brightness.DEFAULT)
        val f = frame(scene())
        val expected = nodeRgb(self, Color(light.backgroundTop).toRgb())
        assertEquals(expected.r / 255f, f.lines[3], 1e-6f)
        assertEquals(expected.g / 255f, f.lines[4], 1e-6f)
        assertEquals(expected.b / 255f, f.lines[5], 1e-6f)
    }

    @Test
    fun `a route that ends at our node sends its pulse to the floor under the viewer`() {
        val s = scene().also { it.onEvent(seen(2, at(1000.0, 0.0)), 0) }
        s.update(0)
        s.onEvent(MeshEvent.Route(listOf(2L, self), 0), 0)
        val arrived = (SceneModel.HOP_SECONDS * sr).toLong() + 1
        val f = frame(s, arrived)
        assertEquals(3, f.spriteCount)
        val head = 2 * stride
        assertEquals(0f, f.sprites[head])
        assertEquals(0f, f.sprites[head + 1])
        assertEquals(0f, f.sprites[head + 2])
    }

    private fun heard(node: Long, kind: PacketKind) = MeshEvent.PacketHeard(node, kind, 5f, -80, 0, false, 0)

    /** A scene with one orb due north that sent a [kind] packet at frame 0, seen halfway through the ripple's life. */
    private fun rippling(kind: PacketKind): Pair<SceneModel, SpatialFrame> {
        val s = scene().also { it.onEvent(seen(2, at(1000.0, 0.0)), 0) }
        // One hop, so the packet draws no hearing edge to our node and the frame holds the ripple alone.
        s.onEvent(heard(2, kind).copy(hopsTaken = 1), 0)
        s.update(0)
        return s to frame(s, (SceneModel.RIPPLE_LIFE_SECONDS / 2 * sr).toLong())
    }

    @Test
    fun `a text ripple is a solid ring on its orb at the flat scenes reach and stroke`() {
        val (s, f) = rippling(PacketKind.Text)
        val rp = s.ripples.single()
        assertEquals(1, f.ringCount)
        assertEquals(2 * SpatialLayout.RING_SEGMENTS, f.lineVertexCount, "a ripple draws no lines")
        val r = f.rings
        // The orb's halo is the first sprite.
        for (i in 0 until 3) assertEquals(f.sprites[i], r[i], "centre axis $i")
        // Halfway: the flat scene's reach of 0.12 plus 0.25 per strength scene radii, at half of it.
        val reach = (0.12f + 0.25f * rp.strength) * SpatialLayout.SIZE_METERS.toFloat() * 0.5f
        assertEquals(reach, r[SpatialFrame.RING_RADIUS], 1e-5f)
        // A text stroke is 2.5 dp plus 2 dp thinning to nothing over its life: 3.5 dp halfway.
        assertEquals((3.5 * SpatialLayout.METERS_PER_DP).toFloat(), r[SpatialFrame.RING_WIDTH], 1e-6f)
        val dim = Brightness.light(Brightness.DEFAULT).dim(s.minuteOfDay).toFloat()
        assertEquals(0.25f * 0.8f * dim, r[SpatialFrame.RING_ALPHA], 1e-5f)
        assertEquals(0f, r[SpatialFrame.RING_DASHES])
    }

    @Test
    fun `a routing ripple is a thinner ring of sixteen dashes`() {
        val (_, f) = rippling(PacketKind.Routing)
        assertEquals(1, f.ringCount)
        assertEquals(16f, f.rings[SpatialFrame.RING_DASHES])
        // 1.5 dp plus half of the 2 dp thinning.
        assertEquals((2.5 * SpatialLayout.METERS_PER_DP).toFloat(), f.rings[SpatialFrame.RING_WIDTH], 1e-6f)
    }

    @Test
    fun `under reduced motion a ripple holds half its reach and only fades`() {
        val s = scene().also { it.onEvent(seen(2, at(1000.0, 0.0)), 0) }
        s.reducedMotion = true
        s.onEvent(heard(2, PacketKind.Text).copy(hopsTaken = 1), 0)
        s.update(0)
        val strength = s.ripples.single().strength
        // Half of the flat scene's reach of 0.12 plus 0.25 per strength scene radii, early and late alike.
        val reach = (0.12f + 0.25f * strength) * SpatialLayout.SIZE_METERS.toFloat() * 0.5f
        val early = frame(s, sr.toLong()).rings.copyOf()
        val late = frame(s, (5 * sr).toLong()).rings
        assertEquals(reach, early[SpatialFrame.RING_RADIUS], 1e-5f)
        assertEquals(reach, late[SpatialFrame.RING_RADIUS], 1e-5f)
        assertTrue(late[SpatialFrame.RING_ALPHA] < early[SpatialFrame.RING_ALPHA], "the ring still fades")
    }

    @Test
    fun `encrypted traffic lays a haze band behind the cloud ahead of every other sprite`() {
        val s = scene().also { it.onEvent(seen(2, at(1000.0, 0.0)), 0) }
        s.onEvent(heard(5, PacketKind.Encrypted), 0)
        val f = frame(s)
        assertEquals(SpatialLayout.HAZE_SPRITES + 2, f.spriteCount)
        assertEquals(2 * SpatialLayout.RING_SEGMENTS, f.lineVertexCount, "encrypted traffic draws no ripple")
        val dim = Brightness.light(Brightness.DEFAULT).dim(s.minuteOfDay)
        for (i in 0 until SpatialLayout.HAZE_SPRITES) {
            val at = i * stride
            assertEquals(SpatialLayout.EYE_METERS.toFloat(), f.sprites[at + 1], "haze $i height")
            assertEquals(SpatialLayout.FAR_METERS.toFloat(), hypot(f.sprites[at], f.sprites[at + 2]), 1e-4f)
            assertEquals(1.4f * SpatialLayout.SIZE_METERS.toFloat(), f.sprites[at + SpatialFrame.SPRITE_RADIUS])
            assertEquals((s.haze * 0.12 * dim).toFloat(), f.sprites[at + SpatialFrame.SPRITE_ALPHA], 1e-6f)
            assertEquals(0f, f.sprites[at + SpatialFrame.SPRITE_CRISP], "haze $i is a soft halo")
        }
    }
}
