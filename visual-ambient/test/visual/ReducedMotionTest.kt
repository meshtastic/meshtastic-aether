package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.mesh.PacketKind
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/** Reduced motion: the cloud turns at half speed and ripples fade in place; expected values are hand computed. */
class ReducedMotionTest {
    private val sr = 48_000

    private fun SceneModel.run(from: Double, to: Double) {
        var t = from
        while (t < to - 1e-9) {
            t += 0.5
            update((t * sr).toLong())
        }
    }

    // Regression: the neutral turn is once in 600 s, so at half speed it is half a turn.
    @Test
    fun `under reduced motion the neutral cloud turns half a turn in ten minutes`() {
        val s = SceneModel(sr).also { it.reducedMotion = true }
        s.update(0)
        s.run(0.0, 600.0)
        assertEquals(PI, s.look.rotation.yawRadians, 1e-9)
        assertEquals(PI / 600.0, s.look.rotation.angularVelocity, 1e-12)
    }

    // Regression: switching the setting mid-turn must bend the turning, never jump the yaw.
    @Test
    fun `turning reduced motion on mid turn keeps the yaw and halves the rest`() {
        val s = SceneModel(sr)
        s.update(0)
        s.run(0.0, 300.0)
        assertEquals(PI, s.look.rotation.yawRadians, 1e-9)
        s.reducedMotion = true
        s.run(300.0, 600.0)
        assertEquals(PI + PI / 2, s.look.rotation.yawRadians, 1e-9)
        s.reducedMotion = false
        s.run(600.0, 900.0)
        assertEquals(PI + PI / 2 + PI, s.look.rotation.yawRadians, 1e-9)
    }

    @Test
    fun `under reduced motion a ripple holds its spread while its progress runs`() {
        val s = SceneModel(sr)
        s.onEvent(MeshEvent.PacketHeard(2, PacketKind.Text, 5f, -80, 0, false, 0), 0)
        s.update(sr.toLong())
        val r = s.ripples.single()
        assertEquals(s.progress(r), s.spread(r), "full motion spreads with progress")
        s.reducedMotion = true
        assertEquals(ReducedMotion.RIPPLE_SPREAD, s.spread(r))
        s.update(5L * sr)
        assertEquals(5.0 / SceneModel.RIPPLE_LIFE_SECONDS, s.progress(r), 1e-9)
        assertEquals(ReducedMotion.RIPPLE_SPREAD, s.spread(r))
    }
}
