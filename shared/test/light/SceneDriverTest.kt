package org.meshtastic.aether.light

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import org.meshtastic.aether.visual.SceneModel
import kotlin.test.Test
import kotlin.test.assertEquals

class SceneDriverTest {
    private val sr = 1000

    // With no view drawing (headless, a closed Android window) the lights must show a packet when it is due, not up to
    // the stale window later and already faded.
    @Test
    fun `an undrawn scene advances every call once stale until a view draws it`() {
        val scene = SceneModel(sr)
        val driver = SceneDriver(staleFrames = 250)
        scene.onEvent(MeshEvent.NodeSeen(7L, null, null, true, 0), 0)
        scene.onEvent(MeshEvent.PacketHeard(7L, PacketKind.Text, 5f, -80, 0, false, 0), 300)
        driver.advance(scene, 100)
        assertEquals(0L, scene.lastFrame)
        driver.advance(scene, 260)
        driver.advance(scene, 300)
        assertEquals(1, scene.ripples.size)
        scene.update(310)
        driver.advance(scene, 320)
        assertEquals(310L, scene.lastFrame)
    }
}
