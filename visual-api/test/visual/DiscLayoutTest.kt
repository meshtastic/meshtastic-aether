package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.Texture
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiscLayoutTest {
    private class Spot : DiscPoint()

    private object TestVisual : SceneVisual {
        override val id = "disc-layout-test"
        override val name = "Test"
        override val description = ""
        override fun create(): VisualInstance = object : VisualInstance {
            override fun onTexture(texture: Texture) = Unit
            override fun onPacket(scene: SceneModel, node: Long, strength: Float) = Unit
            override fun onLayout(scene: SceneModel) = Unit
            override fun step(scene: SceneModel, dtSeconds: Double) = Unit
            override fun flatView() = FlatView { _, _, _, _, _, _, _ -> }
            override fun spatialView() = SpatialView { _, _, _, _ -> }
        }
    }

    private fun unplaced(count: Int): SceneModel {
        val s = SceneModel(1000, TestVisual)
        for (n in 1L..count) s.onEvent(MeshEvent.NodeSeen(n * 7919L, null, null, true, 0), 0)
        return s
    }

    private fun radii(s: SceneModel): List<Double> =
        s.orbs.map { (it.visualState(TestVisual) as DiscPoint).let { p -> hypot(p.x, p.y) } }

    // Regression: the new flag changing the default, which would pull Constellation and Contour off the rim.
    @Test
    fun `unplaced nodes stay on the rim by default`() {
        val s = unplaced(50)
        DiscLayout.place(s, TestVisual) { Spot() }
        for (r in radii(s)) assertTrue(r in 0.94..0.99, "radius $r is off the rim")
    }

    // Regression: scattered nodes landing on the rim or spreading unevenly. A radius of 0.12 + 0.76 * sqrt(u) with u
    // uniform puts (0.6 - 0.12)^2 / 0.76^2 = 40% of nodes under 0.6, none past 0.88.
    @Test
    fun `scattered unplaced nodes fill the disc evenly and never reach the rim`() {
        val s = unplaced(200)
        DiscLayout.place(s, TestVisual, scatterUnplaced = true) { Spot() }
        val r = radii(s)
        for (x in r) assertTrue(x in 0.12..0.88, "radius $x is outside 0.12 to 0.88")
        val inner = r.count { it < 0.6 }
        assertTrue(inner in 60..100, "$inner of 200 radii are under 0.6, expected 30 to 50 percent")
        assertEquals(200, s.orbs.size)
    }

    // Regression: the flag moving nodes that do have a position, which keep their bearing and rank.
    @Test
    fun `scattering leaves placed nodes where they were`() {
        fun place(scatter: Boolean): DiscPoint {
            val s = SceneModel(1000, TestVisual)
            s.onEvent(MeshEvent.Self(1L, null, GeoPoint(45.0, -93.0), 0), 0)
            s.onEvent(MeshEvent.NodeSeen(2L, null, GeoPoint(45.1, -93.0), true, 0), 0)
            s.onEvent(MeshEvent.NodeSeen(3L, null, null, true, 0), 0)
            DiscLayout.place(s, TestVisual, scatterUnplaced = scatter) { Spot() }
            return s.orb(2L)!!.visualState(TestVisual) as DiscPoint
        }
        assertEquals(place(false).x, place(true).x, 1e-12)
        assertEquals(place(false).y, place(true).y, 1e-12)
    }
}
