package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.theme.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** What every visual's tests should show: both views draw, the draft flag is set, and a big mesh stays fast. */
class TemplateVisualTest {
    private val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)

    private fun scene(nodes: Int): SceneModel {
        val s = SceneModel(1000, TemplateVisual)
        for (n in 1L..nodes) s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, 0.0), true, 0), 0)
        s.update(0)
        return s
    }

    @Test
    fun `each node draws one dot in both views`() {
        val s = scene(25)
        val flat = DisplayList()
        FlatScene().emit(s, light, 0.0, 640f, 360f, 2f, flat)
        assertEquals(25, flat.spriteCount)
        val spatial = DisplayList()
        SpatialScene().emit(s, light, 0.0, spatial)
        assertEquals(25, spatial.spriteCount)
    }

    @Test
    fun `a new visual starts as a draft`() {
        assertTrue(TemplateVisual.experimental)
    }

    @Test
    fun `each dot and ripple wears its nodes own color`() {
        val bg = 0xFF0F1017.toInt()
        val testLight = light.copy(backgroundTop = bg)
        val brightNode = 0x0A40C8F0L
        val darkNode = 0x000010L
        val s = SceneModel(1000, TemplateVisual)
        s.onEvent(MeshEvent.NodeSeen(brightNode, null, GeoPoint(0.01, 0.0), true, 0), 0)
        s.onEvent(MeshEvent.NodeSeen(darkNode, null, GeoPoint(0.02, 0.0), true, 0), 0)
        s.update(0)
        s.onEvent(MeshEvent.PacketHeard(brightNode, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(200)
        val flat = DisplayList()
        FlatScene().emit(s, testLight, 0.2, 640f, 360f, 2f, flat)

        val bgRgb = rgbOf(bg)
        val brightColor = nodeRgb(brightNode, bgRgb)
        val darkColor = nodeRgb(darkNode, bgRgb)
        assertEquals(2, flat.spriteCount)
        val group = Group()
        var coresLowRes = false
        for (gi in 0 until flat.groupCount) {
            flat.group(gi, group)
            if (group.pass == ScenePasses.CORES) coresLowRes = group.lowResSoft
        }
        assertTrue(coresLowRes, "soft dots draw on the low-res soft layer")
        val spriteRgbs = (0 until flat.spriteCount).map { si ->
            val at = si * DisplayList.SPRITE_STRIDE
            Rgb(
                (flat.sprites[at + 4] * 255).toInt(),
                (flat.sprites[at + 5] * 255).toInt(),
                (flat.sprites[at + 6] * 255).toInt(),
            )
        }.toSet()
        assertEquals(setOf(brightColor, darkColor), spriteRgbs)
        assertTrue(flat.ringCount >= 1)
        val rAt = 0
        assertEquals(brightColor.r / 255f, flat.rings[rAt + 5], 1e-5f)
        assertEquals(brightColor.g / 255f, flat.rings[rAt + 6], 1e-5f)
        assertEquals(brightColor.b / 255f, flat.rings[rAt + 7], 1e-5f)
    }

    @Test
    fun `two thousand nodes fill a frame without walking every pair`() {
        val s = scene(2000)
        val view = FlatScene()
        val out = DisplayList()
        repeat(5) { view.emit(s, light, 0.0, 1920f, 1080f, 2f, out) }
        val start = TimeSource.Monotonic.markNow()
        repeat(20) { view.emit(s, light, 0.0, 1920f, 1080f, 2f, out) }
        val perFrame = start.elapsedNow().inWholeMicroseconds / 20.0 / 1000
        // A desktop JVM fills this in well under 1 ms, CI's coverage agent and the Wasm and iOS test builds in several
        // times that. The bound catches a frame that walks every pair of nodes, not a few percent of tuning.
        assertTrue(perFrame < 50.0, "$perFrame ms a frame")
    }

    @Test
    fun `spatial dots edges and rings stay on or above the floor and within viewer reach`() {
        val s = SceneModel(1000, TemplateVisual)
        s.onEvent(MeshEvent.Self(1L, null, GeoPoint(45.0, -93.0), 0), 0)
        for (n in 2L..25L) s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(45.0 + n * 0.001, -93.0), true, 0), 0)
        s.onEvent(MeshEvent.Neighbors(2L, listOf(1L, 3L), 0), 0)
        s.onEvent(MeshEvent.PacketHeard(2L, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(200)
        val out = DisplayList()
        SpatialScene().emit(s, light, 0.2, out)
        assertEquals(24, out.spriteCount)
        assertTrue(out.lineVertexCount > 0)
        assertTrue(out.ringCount > 0)
        for (i in 0 until out.spriteCount) {
            val at = i * DisplayList.SPRITE_STRIDE
            assertTrue(SpatialLayout.inReach(out.sprites[at], out.sprites[at + 1], out.sprites[at + 2]))
        }
        for (i in 0 until out.lineVertexCount) {
            val at = i * DisplayList.LINE_STRIDE
            assertTrue(SpatialLayout.inReach(out.lines[at], out.lines[at + 1], out.lines[at + 2]))
        }
        for (i in 0 until out.ringCount) {
            val at = i * DisplayList.RING_STRIDE
            assertTrue(SpatialLayout.inReach(out.rings[at], out.rings[at + 1], out.rings[at + 2]))
        }
    }
}
