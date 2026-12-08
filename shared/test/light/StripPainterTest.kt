package org.meshtastic.aether.light

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.visual.Rgb
import org.meshtastic.aether.visual.SceneModel
import org.meshtastic.aether.visual.nodeRgb
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StripPainterTest {
    private val sr = 1000
    private val node = 0x1234ABCDL
    private val leds = 10

    private fun scene() = SceneModel(sr).also {
        it.linked = true
        it.onEvent(MeshEvent.NodeSeen(node, null, null, true, 0), 0)
    }

    private fun red(out: ByteArray, led: Int) = out[led * 3].toInt() and 0xFF

    private fun paint(painter: StripPainter, scene: SceneModel, frame: Long): ByteArray {
        scene.update(frame)
        return ByteArray(leds * 3).also { painter.paint(scene, frame, leds, it) }
    }

    @Test
    fun `a lone node fills the strip in its own node color`() {
        val out = paint(StripPainter(sr), scene(), 0)
        val color = nodeRgb(node, Rgb(0, 0, 0))
        val brightest = maxOf(color.r, color.g, color.b)
        val lit = intArrayOf(out[0].toInt() and 0xFF, out[1].toInt() and 0xFF, out[2].toInt() and 0xFF)
        val scale = lit.max().toDouble() / brightest
        assertTrue(scale > 0.0)
        assertEquals(color.r * scale, lit[0].toDouble(), 1.5)
        assertEquals(color.g * scale, lit[1].toDouble(), 1.5)
        assertEquals(color.b * scale, lit[2].toDouble(), 1.5)
        for (led in 1 until leds) assertEquals(red(out, 0), red(out, led))
    }

    @Test
    fun `a packet brightens its node when its ripple starts and fades after`() {
        val scene = scene()
        val painter = StripPainter(sr)
        val rest = red(paint(painter, scene, 0), 0)
        scene.onEvent(MeshEvent.PacketHeard(node, PacketKind.Text, 5f, -80, 0, false, 0), 500)
        assertEquals(rest, red(paint(painter, scene, 400), 0))
        val flash = red(paint(painter, scene, 500), 0)
        val later = red(paint(painter, scene, 3_000), 0)
        assertTrue(flash > rest)
        assertTrue(later in rest until flash)
    }

    @Test
    fun `a note no node stands for lifts the strip only once it sounds`() {
        val scene = scene()
        val painter = StripPainter(sr)
        val rest = red(paint(painter, scene, 0), 0)
        painter.onNote(NoteEvent(800, Voice.entries.first(), 220.0, 1f, 0f, 0f, 100, 0.5f, node = null))
        assertEquals(rest, red(paint(painter, scene, 700), 0))
        assertTrue(red(paint(painter, scene, 800), 0) > rest)
    }

    @Test
    fun `a note for our own node flares its slot once it sounds though it has no orb`() {
        val self = 0x0010E010L
        val scene = SceneModel(sr).also {
            it.linked = true
            it.onEvent(MeshEvent.Self(self, null, null, 0), 0)
        }
        val painter = StripPainter(sr)
        val rest = red(paint(painter, scene, 0), 0)
        painter.onNote(NoteEvent(800, Voice.entries.first(), 220.0, 1f, 0f, 0f, 100, 0.5f, node = self))
        assertEquals(rest, red(paint(painter, scene, 700), 0))
        assertTrue(red(paint(painter, scene, 800), 0) > rest)
    }

    @Test
    fun `a node that takes a leaving node's place at the same count lights the strip at once`() {
        val gone = 0x00E01010L
        val joined = 0x001010E0L
        val scene = SceneModel(sr).also {
            it.linked = true
            it.onEvent(MeshEvent.NodeSeen(gone, null, null, true, 0), 0)
        }
        val painter = StripPainter(sr)
        val out = paint(painter, scene, 0)
        assertEquals(gone, closest(out, 0, gone, joined))
        scene.onEvent(MeshEvent.NodeGone(gone, 0), 100)
        scene.onEvent(MeshEvent.NodeSeen(joined, null, null, true, 0), 100)
        assertEquals(joined, closest(paint(painter, scene, 100), 0, gone, joined))
    }

    @Test
    fun `west hangs at the start of the strip our node in the middle and east at the end`() {
        val origin = GeoPoint(45.0, -122.0)
        val self = 0x0010E010L
        val west = 0x00E01010L
        val east = 0x001010E0L
        val scene = SceneModel(sr).also {
            it.linked = true
            it.onEvent(MeshEvent.Self(self, null, origin, 0), 0)
            it.onEvent(MeshEvent.NodeSeen(east, null, GeoPoint(45.0, -121.9), true, 0), 0)
            it.onEvent(MeshEvent.NodeSeen(west, null, GeoPoint(45.0, -122.1), true, 0), 0)
        }
        // Node colors come from the node number's bytes, so these three are red, green and blue.
        val out = ByteArray(9 * 3)
        StripPainter(sr).paint(scene.also { it.update(0) }, 0, 9, out)
        assertEquals(closest(out, 0, west, self, east), west)
        assertEquals(closest(out, 4, west, self, east), self)
        assertEquals(closest(out, 8, west, self, east), east)
    }

    /** Which of [nodes] the color at [led] is a dimmed copy of, by the angle between the colors. */
    private fun closest(out: ByteArray, led: Int, vararg nodes: Long): Long = nodes.maxBy { node ->
        val c = nodeRgb(node, Rgb(0, 0, 0))
        val r = (out[led * 3].toInt() and 0xFF).toDouble()
        val g = (out[led * 3 + 1].toInt() and 0xFF).toDouble()
        val b = (out[led * 3 + 2].toInt() and 0xFF).toDouble()
        val dot = r * c.r + g * c.g + b * c.b
        val nodeLength = kotlin.math.sqrt((c.r * c.r + c.g * c.g + c.b * c.b).toDouble())
        dot / (kotlin.math.sqrt(r * r + g * g + b * b) * nodeLength)
    }

    @Test
    fun `with no node the strip stays dark`() {
        val scene = SceneModel(sr)
        val out = ByteArray(leds * 3) { 7 }
        StripPainter(sr).paint(scene, 0, leds, out)
        assertTrue(out.all { it == 0.toByte() })
    }

    @Test
    fun `nodes hang by bearing with north in the middle and south at the ends as Strands hangs them`() {
        val origin = GeoPoint(45.0, -122.0)
        assertEquals(PI, stripKey(1, origin, GeoPoint(45.1, -122.0)), 1e-9)
        assertEquals(0.0, stripKey(1, origin, GeoPoint(44.9, -122.0)), 1e-9)
        assertEquals(PI / 2, stripKey(1, origin, GeoPoint(45.0, -122.1)), 1e-9)
        assertEquals(3 * PI / 2, stripKey(1, origin, GeoPoint(45.0, -121.9)), 1e-9)
    }

    @Test
    fun `a node just across the antimeridian hangs on the side it lies`() {
        assertEquals(3 * PI / 2, stripKey(1, GeoPoint(0.0, 179.9), GeoPoint(0.0, -179.9)), 1e-9)
        assertEquals(PI / 2, stripKey(1, GeoPoint(0.0, -179.9), GeoPoint(0.0, 179.9)), 1e-9)
    }
}
