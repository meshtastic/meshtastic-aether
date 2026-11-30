package org.meshtastic.aether.visual

import org.meshtastic.aether.Visuals
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.Brightness
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Every registered visual's spatial view stays where a headset, phone AR and WebXR can show it: finite, on or above
 * the floor and within [SpatialLayout.REACH_METERS] of the viewer's eyes, with sizes and opacities a renderer can
 * draw. A visual that drew through the floor, at infinity or as NaN would pass every flat review and still break the
 * spatial views nobody can check without a headset.
 */
class SpatialBoundsTest {
    private val sr = 48_000
    private val origin = GeoPoint(45.0, -93.0, 250)
    private val light = Brightness.light(Brightness.DEFAULT)

    private fun at(distanceMeters: Double, bearingDeg: Double, altitude: Int?): GeoPoint {
        val b = bearingDeg * PI / 180.0
        val dLat = distanceMeters * cos(b) / 111_320.0
        val dLon = distanceMeters * sin(b) / (111_320.0 * cos(origin.lat * PI / 180.0))
        return GeoPoint(origin.lat + dLat, origin.lon + dLon, altitude)
    }

    /**
     * Our node at the origin and nodes from on top of it to 80 km out at every bearing and from sea level to a
     * mountain, plus two with no position, every one heard in turn with each packet kind and some edges between them.
     */
    private fun busyScene(visual: SceneVisual): SceneModel {
        val s = SceneModel(sr, visual)
        s.onEvent(MeshEvent.Self(SELF, null, origin, 0), 0)
        val distances = doubleArrayOf(0.0, 15.0, 400.0, 3_000.0, 12_000.0, 80_000.0)
        var node = SELF + 1
        for ((i, d) in distances.withIndex()) {
            for (bearing in 0 until 360 step 45) {
                val altitude = listOf(null, 0, 3_000)[(i + bearing / 45) % 3]
                s.onEvent(MeshEvent.NodeSeen(node++, null, at(d, bearing + 7.0 * i, altitude), true, 0), 0)
            }
        }
        s.onEvent(MeshEvent.NodeSeen(node++, null, null, true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(node, null, null, true, 0), 0)
        val last = node
        for (n in SELF + 1..last) {
            val kind = PacketKind.entries[(n % PacketKind.entries.size).toInt()]
            val due = (n - SELF) * sr / 10
            s.onEvent(MeshEvent.PacketHeard(n, kind, 5f, -80, (n % 4).toInt(), false, 0), due)
        }
        s.onEvent(MeshEvent.Neighbors(SELF + 1, listOf(SELF + 2, SELF + 9, SELF + 30, SELF), 0), 0)
        s.onEvent(MeshEvent.Route(listOf(SELF, SELF + 5, SELF + 20, SELF + 47), 0), 0)
        return s
    }

    private fun check(label: String, out: DisplayList) {
        val s = out.sprites
        for (i in 0 until out.spriteCount) {
            val at = i * DisplayList.SPRITE_STRIDE
            point(label, "sprite $i", s, at)
            size(label, "sprite $i radius", s[at + SpatialFrame.SPRITE_RADIUS])
            opacity(label, "sprite $i", s[at + SpatialFrame.SPRITE_ALPHA])
        }
        val l = out.lines
        for (i in 0 until out.lineVertexCount) {
            val at = i * DisplayList.LINE_STRIDE
            point(label, "line vertex $i", l, at)
            opacity(label, "line vertex $i", l[at + SpatialFrame.LINE_ALPHA])
        }
        val r = out.rings
        for (i in 0 until out.ringCount) {
            val at = i * DisplayList.RING_STRIDE
            point(label, "ring $i", r, at)
            size(label, "ring $i radius", r[at + SpatialFrame.RING_RADIUS])
            size(label, "ring $i width", r[at + SpatialFrame.RING_WIDTH])
            opacity(label, "ring $i", r[at + SpatialFrame.RING_ALPHA])
        }
    }

    private fun point(label: String, what: String, a: FloatArray, at: Int) {
        if (!SpatialLayout.inReach(a[at], a[at + 1], a[at + 2])) {
            fail("$label: $what at ${a[at]}, ${a[at + 1]}, ${a[at + 2]} is out of reach")
        }
    }

    private fun size(label: String, what: String, v: Float) =
        assertTrue(v.isFinite() && v >= 0f, "$label: $what is $v")

    private fun opacity(label: String, what: String, v: Float) =
        assertTrue(v.isFinite() && v in 0f..1f, "$label: $what opacity is $v")

    /** Steps [s] for [seconds] at ten frames a second and checks every frame its spatial view draws. */
    private fun run(label: String, s: SceneModel, seconds: Int) {
        val view = SpatialScene()
        val out = DisplayList()
        var drew = false
        for (k in 0..seconds * STEPS_PER_SECOND) {
            val frame = k.toLong() * sr / STEPS_PER_SECOND
            s.update(frame)
            view.emit(s, light, frame.toDouble() / sr, out)
            check("$label at ${k.toDouble() / STEPS_PER_SECOND} s", out)
            drew = drew || out.spriteCount + out.lineVertexCount + out.ringCount > 0
        }
        assertTrue(drew, "$label drew nothing")
    }

    @Test
    fun `every visual keeps a busy mesh within reach of the viewer`() {
        for (v in Visuals.all) run(v.id, busyScene(v), seconds = 30)
    }

    @Test
    fun `every visual stays within reach while it hands over to and from the default`() {
        for (other in Visuals.all - Visuals.default) {
            for ((from, to) in listOf(Visuals.default to other, other to Visuals.default)) {
                val s = busyScene(from)
                s.update(0)
                s.switchTo(to, seconds = 4.0)
                run("${from.id} to ${to.id}", s, seconds = 6)
            }
        }
    }

    @Test
    fun `reach is the floor up and a sphere around the eyes`() {
        val eye = SpatialLayout.EYE_METERS.toFloat()
        val reach = SpatialLayout.REACH_METERS.toFloat()
        assertTrue(SpatialLayout.inReach(0f, 0f, 0f), "the floor under the viewer")
        assertTrue(SpatialLayout.inReach(0f, eye, -reach), "straight ahead at the rim")
        assertTrue(!SpatialLayout.inReach(0f, -0.01f, 0f), "under the floor")
        assertTrue(!SpatialLayout.inReach(0f, eye, -reach - 0.01f), "past the rim")
        assertTrue(!SpatialLayout.inReach(0f, eye + reach + 0.01f, 0f), "above the dome")
        assertTrue(!SpatialLayout.inReach(Float.NaN, eye, 0f), "NaN")
        assertTrue(!SpatialLayout.inReach(0f, eye, Float.NEGATIVE_INFINITY), "infinity")
    }

    private companion object {
        const val SELF = 1L
        const val STEPS_PER_SECOND = 10
    }
}
