package org.meshtastic.aether.visual

import org.meshtastic.aether.log.Log
import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.NodeAllowance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SceneFrameTimingTest {
    private val scene = SceneModel(48_000)
    private val spatial = Any()

    // Regression: only the flat scene fed the timing, so an AR or XR view's slow frames never shrank the node budget.
    @Test
    fun `a spatial view times its frames in place of the flat scene`() {
        var flat = 0L
        var view = 7_000_000_000L
        repeat(60) {
            flat += SIXTY_HZ
            scene.recordFrame(flat)
            if (it % 2 == 0) {
                view += THIRTY_HZ
                scene.recordFrame(view, spatial)
            }
        }
        val report = assertNotNull(scene.frameStats.takeReport())
        assertEquals(30.0, report.fps, 0.01)
        assertEquals(THIRTY_HZ / 1e6, report.worstMs, 0.01)
    }

    // The two loops need not read one clock, so no frame time may be taken across a hand-over.
    @Test
    fun `the flat scene is timed again once the view ends with no frame time across the switch`() {
        var view = 0L
        repeat(10) {
            view += THIRTY_HZ
            scene.recordFrame(view, spatial)
        }
        scene.frameTiming.end(spatial)
        var flat = 900_000_000_000L
        repeat(11) {
            flat += SIXTY_HZ
            scene.recordFrame(flat)
        }
        val report = assertNotNull(scene.frameStats.takeReport())
        assertEquals(THIRTY_HZ / 1e6, report.worstMs, 0.01)
        assertTrue(report.fps > 39.0, "fps ${report.fps} took a frame time across the switch")
    }

    @Test
    fun `slow frames during a visual handover do not shrink the node budget`() {
        val savedAllowance = NodeAllowance.nodes
        val savedSinks = Log.sinks
        NodeAllowance.nodes = NodeAllowance.FLOOR
        Log.sinks = emptyList()
        try {
            for (n in 1L..400L) scene.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, 0.0), true, 0), 0)
            scene.update(0)
            var now = 0L
            val endWarm = now + 20 * 1_000_000_000L
            while (now < endWarm) {
                now += SIXTY_HZ
                scene.recordFrame(now, refreshHz = 60f)
            }
            val grown = NodeAllowance.nodes
            assertTrue(grown > NodeAllowance.FLOOR, "expected allowance to grow before switch, was $grown")

            scene.frameStats.takeReport()
            scene.switchTo(ConstellationVisual, seconds = 4.0)
            // Drive 5 s of slow alternating frames while leaving is still active (before scene.update finishes it).
            val slowEnd = now + 5 * 1_000_000_000L
            var slowIndex = 0
            while (now < slowEnd) {
                now += if (slowIndex % 4 == 0) FIFTY_MS else SIXTY_HZ
                scene.recordFrame(now, refreshHz = 60f)
                slowIndex++
            }
            assertEquals(grown, NodeAllowance.nodes, "handover must protect allowance from shrinking")
            val handoverStats = assertNotNull(scene.frameStats.takeReport())
            assertTrue(handoverStats.frames > 0, "frame stats still record during handover")

            // Finish the handover via scene.update and confirm sustained slow frames afterwards do shrink the budget.
            scene.update(scene.lastFrame + 4L * scene.sampleRate)
            val afterEnd = now + 6 * 1_000_000_000L
            var afterIndex = 0
            while (now < afterEnd) {
                now += if (afterIndex % 4 == 0) FIFTY_MS else SIXTY_HZ
                scene.recordFrame(now, refreshHz = 60f)
                afterIndex++
            }
            assertTrue(NodeAllowance.nodes < grown, "slow frames after handover finishes shrink allowance")
        } finally {
            Log.sinks = savedSinks
            NodeAllowance.nodes = savedAllowance
        }
    }

    private companion object {
        const val SIXTY_HZ = 16_666_667L
        const val THIRTY_HZ = 33_333_333L
        const val FIFTY_MS = 50_000_000L
    }
}
