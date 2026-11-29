package org.meshtastic.aether.visual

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

    private companion object {
        const val SIXTY_HZ = 16_666_667L
        const val THIRTY_HZ = 33_333_333L
    }
}
