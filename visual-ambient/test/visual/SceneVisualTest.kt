package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.theme.SceneLight
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SceneVisualTest {
    private class Recorder : VisualInstance {
        val packets = ArrayList<Long>()
        var layouts = 0
        var steps = 0
        var textures = 0

        override fun onTexture(texture: Texture) {
            textures++
        }

        override fun onPacket(scene: SceneModel, node: Long, strength: Float) {
            packets += node
        }

        override fun onLayout(scene: SceneModel) {
            layouts++
        }

        override fun step(scene: SceneModel, dtSeconds: Double) {
            steps++
        }

        override fun flatView() = FlatView { _, _, _, _, _, _, _ -> }

        override fun spatialView() = SpatialView { _: SceneModel, _: SceneLight, _: Double, _: DisplayList -> }
    }

    private class Fixed(val instance: Recorder) : SceneVisual {
        override val id = "test"
        override val name = "Test"
        override val description = "Records what the scene tells it."

        override fun create(): VisualInstance = instance
    }

    @Test
    fun `the scene steps its visual and lays it out on a new node and tells it each packet once but not its echoes`() {
        val rec = Recorder()
        val sr = 1000
        val s = SceneModel(sr, Fixed(rec))
        assertSame(rec, s.visual)
        s.onEvent(MeshEvent.NodeSeen(7, null, GeoPoint(1.0, 1.0), true, 0), 0)
        s.update(sr.toLong())
        assertEquals(1, rec.steps)
        assertEquals(1, rec.layouts, "a new node lays the scene out")
        s.onEvent(MeshEvent.PacketHeard(7, PacketKind.Text, 5f, -80, 2, false, 0), sr * 2L)
        s.update(sr * 5L)
        assertEquals(listOf(7L), rec.packets, "the packet sounds once; its hop echoes are the scene's own ripples")
        assertTrue(s.ripples.size > 1, "the echoes still ripple")
    }

    @Test
    fun `the ambient visual is the default and reports its turning`() {
        val s = SceneModel(1000)
        assertTrue(s.visual is AmbientInstance)
        assertEquals(s.look.rotation.direction, s.visual.turningDirection)
    }
}
