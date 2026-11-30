package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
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
}
