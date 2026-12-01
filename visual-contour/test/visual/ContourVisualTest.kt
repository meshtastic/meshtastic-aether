package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.Rng
import org.meshtastic.aether.theme.SceneLight
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

class ContourVisualTest {
    private val sr = 1000
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)

    /** [nodes] nodes in a spiral round our node, a hill to the north and a valley to the south. */
    private fun scene(nodes: Int, altitude: (Long) -> Int? = { n -> hill(n, nodes) }): SceneModel {
        val s = SceneModel(sr, ContourVisual)
        s.onEvent(MeshEvent.Self(0L, null, GeoPoint(45.0, -93.0, 300), 0), 0)
        for (n in 1L..nodes) {
            val angle = n * GOLDEN
            val r = 0.002 * n
            val p = GeoPoint(45.0 + r * cos(angle), -93.0 + r * sin(angle), altitude(n))
            s.onEvent(MeshEvent.NodeSeen(n, null, p, true, 0), 0)
        }
        s.update(0)
        return s
    }

    private fun hill(n: Long, nodes: Int): Int = (300 + 200 * cos(n * GOLDEN) * n / nodes).toInt()

    private fun field(s: SceneModel) = (s.visual as ContourInstance).field

    @Test
    fun `the flat map draws contour lines and a ring for each node`() {
        val s = scene(40)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertTrue(flat.lineVertexCount > 100, "${flat.lineVertexCount / 2} contour segments")
        // One ring per node, plus the anchor's.
        assertEquals(41, flat.ringCount)
        assertEquals(0, flat.spriteCount, "lines and rings only")
    }

    @Test
    fun `the spatial view stands each contour line level at its height`() {
        val s = scene(40)
        val out = DisplayList()
        SpatialScene().emit(s, light, 0.0, out)
        assertEquals(0, out.spriteCount, "lines and rings only")
        val group = Group()
        out.group(0, group)
        assertTrue(group.segmentEnd > 50, "${group.segmentEnd} contour segments")
        val l = out.lines
        var lowest = Float.MAX_VALUE
        var highest = -Float.MAX_VALUE
        for (seg in group.segmentStart until group.segmentEnd) {
            val y0 = l[2 * seg * DisplayList.LINE_STRIDE + 1]
            val y1 = l[(2 * seg + 1) * DisplayList.LINE_STRIDE + 1]
            assertEquals(y0, y1, 1e-5f, "segment $seg is level")
            lowest = minOf(lowest, y0)
            highest = maxOf(highest, y0)
        }
        // Between shin and waist, below the eyes, and spread over that band rather than on one plane.
        assertTrue(lowest >= 0.15f && highest <= 0.9f, "lines from $lowest to $highest m")
        assertTrue(highest - lowest > 0.25f, "lines from $lowest to $highest m")
    }

    @Test
    fun `a mesh that reports no altitude draws no contour lines but still marks its nodes`() {
        val s = scene(40) { null }
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertEquals(0, flat.lineVertexCount)
        assertEquals(41, flat.ringCount)
    }

    @Test
    fun `the terrain settles slowly when a node climbs`() {
        val s = scene(40) { 300 }
        val field = field(s)
        val node = 20L
        val mark = s.orb(node)!!.visualState(ContourVisual) as Mark
        val before = field.at(mark.x, mark.y)
        s.onEvent(MeshEvent.NodeSeen(node, null, s.orb(node)!!.position!!.copy(altitudeM = 1300), true, 0), 0)
        s.update(sr.toLong())
        val afterOne = field.at(mark.x, mark.y)
        s.update(60L * sr)
        val settled = field.at(mark.x, mark.y)
        assertTrue(settled - before > 300, "the hill rose ${settled - before} m")
        assertTrue(afterOne - before < (settled - before) / 4, "a second in it had risen ${afterOne - before} m")
    }

    @Test
    fun `the lines creep one spacing in tens of seconds`() {
        val s = scene(40)
        s.update(10L * sr)
        assertEquals(10.0 / AltitudeField.SECONDS_PER_LEVEL, field(s).drift, 1e-9)
        assertTrue(AltitudeField.SECONDS_PER_LEVEL >= 20.0)
    }

    @Test
    fun `the terrain is an island so every line closes inside the rim`() {
        val s = scene(40)
        val f = field(s)
        // Just past the rim, clear of the grid points inside it that the reading blends in.
        val rim = (0 until 360 step 10).map { f.at(1.05 * cos(it * PI / 180), 1.05 * sin(it * PI / 180)) }
        // The rim sits at the lowest altitude reported, so no line above it can cross the rim.
        for (v in rim) assertEquals(rim.min(), v, 1.0)
        assertTrue(f.at(0.0, -0.3) - rim.min() > 50, "the hill stands ${f.at(0.0, -0.3) - rim.min()} m above the shore")
    }

    @Test
    fun `our own node altitude shapes the terrain`() {
        // Every other node at 100 m and ours at 300 m: a hill at the centre where we stand.
        val s = scene(40) { 100 }
        val f = field(s)
        assertTrue(f.at(0.0, 0.0) - f.at(0.0, 0.6) > 50, "the centre stands ${f.at(0.0, 0.0) - f.at(0.0, 0.6)} m up")
    }

    @Test
    fun `the lines go as soon as no node reports an altitude`() {
        val s = scene(40)
        val flat = DisplayList()
        val view = FlatScene()
        view.emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertTrue(flat.lineVertexCount > 0)
        s.onEvent(MeshEvent.Self(0L, null, GeoPoint(45.0, -93.0), 0), 0)
        for (n in 1L..40) {
            val p = s.orb(n)!!.position!!
            s.onEvent(MeshEvent.NodeSeen(n, null, p.copy(altitudeM = null), true, 0), 0)
        }
        s.update(1)
        view.emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertEquals(0, flat.lineVertexCount)
        assertEquals(41, flat.ringCount)
    }

    @Test
    fun `under reduced motion the lines hold still`() {
        val s = scene(40)
        s.reducedMotion = true
        s.update(10L * sr)
        assertEquals(0.0, field(s).drift)
    }

    @Test
    fun `terrain runs from teal through green to sand`() {
        assertEquals(0xFF2E8FA6.toInt(), terrain(0.0))
        assertEquals(0xFF67EA94.toInt(), terrain(0.5))
        assertEquals(0xFFF2CF8A.toInt(), terrain(1.0))
    }

    @Test
    fun `a rough terrain stays within what a headset draws in a frame`() {
        // 400 nodes each at its own random altitude, the roughest terrain a mesh can make.
        val s = scene(400) { n -> (SceneModel.unit(Rng.mix(n)) * 1500).toInt() }
        val out = DisplayList()
        SpatialScene().emit(s, light, 0.0, out)
        // Android XR's mesh holds 2,048 line segments a frame; Contour's lines and one stake a node leave room.
        assertTrue(out.lineVertexCount / 2 < 1600, "${out.lineVertexCount / 2} segments")
    }

    @Test
    fun `contour is a finished visual the picker offers`() {
        assertFalse(ContourVisual.experimental)
    }

    @Test
    fun `two thousand nodes fill a frame without walking every pair`() {
        val s = scene(2000)
        for (view in listOf("flat", "spatial")) {
            val flat = FlatScene()
            val spatial = SpatialScene()
            val out = DisplayList()
            val frame = { if (view == "flat") flat.emit(s, light, 0.0, 1920f, 1080f, 2f, out) else spatial.emit(s, light, 0.0, out) }
            repeat(20) { frame() }
            // The best of three batches, so a busy CI runner's stall in one batch does not count against the visual.
            val perFrame = (1..3).minOf {
                val start = TimeSource.Monotonic.markNow()
                repeat(10) { frame() }
                start.elapsedNow().inWholeMicroseconds / 10.0 / 1000
            }
            // A desktop JVM fills this in a millisecond or two, CI's coverage agent and the Wasm and iOS test builds in
            // several times that. The bound catches a frame that walks every pair of nodes, not tuning.
            assertTrue(perFrame < 50.0, "$view: $perFrame ms a frame")
        }
    }

    private companion object {
        const val GOLDEN = PI * (3 - 2.2360679775)
    }
}
