package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class HolidayVisualTest {
    private val sr = 1000
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
    private val blackout = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 0.0, keepBlack = true, gain = 0.0)
    private val origin = GeoPoint(45.0, -93.0)

    private fun at(km: Double, bearingDeg: Double): GeoPoint {
        val b = bearingDeg * PI / 180.0
        return GeoPoint(origin.lat + km * cos(b) / 111.32, origin.lon + km * sin(b) / (111.32 * cos(origin.lat * PI / 180.0)))
    }

    private fun scene(nodes: Int): SceneModel {
        val s = SceneModel(sr, HolidayVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        for (n in 1L..nodes) {
            s.onEvent(MeshEvent.NodeSeen(n, null, at(0.3 * n, n * GOLDEN_DEG), true, 0), 0)
        }
        s.update(0)
        return s
    }

    private fun ornament(s: SceneModel, node: Long) = s.orb(node)!!.visualState(HolidayVisual) as Ornament

    @Test
    fun `holiday visual is finished and draws tree snow star and ornaments in both views`() {
        assertFalse(HolidayVisual.experimental)
        assertEquals("holiday", HolidayVisual.id)

        val s = scene(24)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 800f, 600f, 2f, flat)
        assertTrue(flat.lineVertexCount > 0, "expected tree boughs and star rays in flat view")
        assertTrue(flat.spriteCount >= 24 + SnowField.FLAKE_COUNT, "expected snow and ornaments in flat view")
        assertTrue(flat.ringCount >= 1, "expected star topper ring in flat view")

        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.0, spatial)
        assertTrue(spatial.lineVertexCount > 0, "expected 3D tree boughs in spatial view")
        assertTrue(spatial.spriteCount >= 24, "expected 3D ornaments and snow in spatial view")
        assertTrue(spatial.ringCount >= 1, "expected star topper ring in spatial view")
    }

    @Test
    fun `nearer nodes sit higher toward the star topper than farther nodes`() {
        val s = SceneModel(sr, HolidayVisual)
        s.onEvent(MeshEvent.Self(0L, null, origin, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(1L, null, at(0.5, 25.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(2L, null, at(15.0, 25.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(3L, null, null, true, 0), 0)
        s.update(0)

        val nearTier = ornament(s, 1L).tier
        val farTier = ornament(s, 2L).tier
        assertTrue(nearTier < farTier, "expected near tier $nearTier < far tier $farTier")
    }

    // Regression: on MQTT most nodes report no position, the layout puts them all on its rim, and the tree showed them
    // as one thick band along its lowest boughs.
    @Test
    fun `nodes with no position spread over the tree instead of a band at its base`() {
        val s = SceneModel(sr, HolidayVisual)
        for (n in 1L..300L) s.onEvent(MeshEvent.NodeSeen(n, null, null, true, 0), 0)
        s.update(0)
        val tiers = (1L..300L).map { ornament(s, it).tier }
        val nearBase = tiers.count { it > 0.85 }
        val upperHalf = tiers.count { it < 0.5 }
        assertTrue(nearBase < 60, "$nearBase of 300 sit in the lowest tenth of the tree")
        assertTrue(upperHalf > 30, "only $upperHalf of 300 sit in the upper half")
    }

    @Test
    fun `packet heard creates a ripple and sparks the ornament`() {
        val s = scene(10)
        s.onEvent(MeshEvent.PacketHeard(3L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(100)
        assertTrue(ornament(s, 3L).flare > 0.0)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.1, 800f, 600f, 2f, flat)
        assertTrue(flat.ringCount >= 2, "expected star ring plus packet ripple")
    }

    @Test
    fun `reduced motion slows snowfall and holds ripples in place`() {
        val normal = scene(8)
        normal.onEvent(MeshEvent.PacketHeard(1L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        normal.update(200)
        val earlyNormal = normal.spread(normal.ripples.first())
        normal.update(2000)
        val lateNormal = normal.spread(normal.ripples.first())

        val reduced = scene(8)
        reduced.reducedMotion = true
        reduced.onEvent(MeshEvent.PacketHeard(1L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        reduced.update(200)
        val earlyReduced = reduced.spread(reduced.ripples.first())
        reduced.update(2000)
        val lateReduced = reduced.spread(reduced.ripples.first())

        assertTrue(lateNormal > earlyNormal, "normal ripple should grow: $earlyNormal -> $lateNormal")
        assertEquals(earlyReduced, lateReduced, 1e-9, "reduced motion ripple should stay in place")

        // Reduced motion halves snowfall displacement over the same elapsed time.
        val nOut = DisplayList()
        val rOut = DisplayList()
        FlatScene().emit(normal, light, 2.0, 800f, 600f, 2f, nOut)
        FlatScene().emit(reduced, light, 2.0, 800f, 600f, 2f, rOut)
        assertTrue(nOut.sprites[1] != rOut.sprites[1], "reduced motion should slow snowfall")
    }

    @Test
    fun `blackout turns backdrop black and zeroes all alphas`() {
        val s = scene(12)
        val flat = DisplayList()
        FlatScene().emit(s, blackout, 0.0, 800f, 600f, 2f, flat)
        assertEquals(DisplayList.BLACK, flat.top)
        assertEquals(DisplayList.BLACK, flat.bottom)
        for (i in 0 until flat.spriteCount) {
            assertEquals(0f, flat.sprites[i * DisplayList.SPRITE_STRIDE + 7])
        }
        for (i in 0 until flat.lineVertexCount) {
            assertEquals(0f, flat.lines[i * DisplayList.LINE_STRIDE + 6])
        }
        for (i in 0 until flat.ringCount) {
            assertEquals(0f, flat.rings[i * DisplayList.RING_STRIDE + 8])
        }
    }

    @Test
    fun `all spatial primitives stay on or above the floor and within reach`() {
        val s = scene(60)
        s.onEvent(MeshEvent.PacketHeard(5L, PacketKind.Text, 5f, -80, 1, false, 0), 0)
        s.onEvent(MeshEvent.Neighbors(1L, listOf(2L, 3L, 10L), 0), 0)
        s.update(500)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.5, spatial)
        for (i in 0 until spatial.spriteCount) {
            val at = i * DisplayList.SPRITE_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.sprites[at], spatial.sprites[at + 1], spatial.sprites[at + 2]),
                "sprite $i out of reach",
            )
        }
        for (i in 0 until spatial.lineVertexCount) {
            val at = i * DisplayList.LINE_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.lines[at], spatial.lines[at + 1], spatial.lines[at + 2]),
                "line vertex $i out of reach",
            )
        }
        for (i in 0 until spatial.ringCount) {
            val at = i * DisplayList.RING_STRIDE
            assertTrue(
                SpatialLayout.inReach(spatial.rings[at], spatial.rings[at + 1], spatial.rings[at + 2]),
                "ring $i out of reach",
            )
        }
    }

    @Test
    fun `two thousand nodes emit a frame in under fifty milliseconds`() {
        val s = scene(2000)
        val flatView = FlatScene()
        val spatialView = SpatialScene()
        val out = DisplayList()
        // Warm up buffers once before timing.
        flatView.emit(s, light, 0.0, 1920f, 1080f, 2f, out)
        spatialView.emit(s, light, 0.0, out)

        val t0 = TimeSource.Monotonic.markNow()
        flatView.emit(s, light, 0.5, 1920f, 1080f, 2f, out)
        val flatMs = t0.elapsedNow().inWholeMilliseconds
        assertTrue(flatMs < FRAME_BUDGET_MS, "flat emit took $flatMs ms")

        val t1 = TimeSource.Monotonic.markNow()
        spatialView.emit(s, light, 0.5, out)
        val spatialMs = t1.elapsedNow().inWholeMilliseconds
        assertTrue(spatialMs < FRAME_BUDGET_MS, "spatial emit took $spatialMs ms")
    }

    private companion object {
        const val GOLDEN_DEG = 137.508
        const val FRAME_BUDGET_MS = 50L
    }
}
