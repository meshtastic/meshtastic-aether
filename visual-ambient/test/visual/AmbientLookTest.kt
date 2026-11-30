package org.meshtastic.aether.visual

import org.meshtastic.aether.mesh.MeshEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The ambient look keeps its own per-node state, derived from the scene's facts and rebuilt only when they change. */
class AmbientLookTest {
    private fun scene() = SceneModel(48_000)

    @Test
    fun `an orb carries no look state until the look first asks for it`() {
        val s = scene().also { it.onEvent(MeshEvent.NodeSeen(1, "a", null, true, 0), 0) }
        assertNull(s.orb(1)!!.visualState(AmbientVisual))
        val st = s.look.style(s.orb(1)!!)
        assertSame(st, s.orb(1)!!.visualState(AmbientVisual))
        assertSame(st, s.look.style(s.orb(1)!!))
    }

    @Test
    fun `a health report reshapes the style and a repeated announcement does not bump the facts`() {
        val s = scene().also { it.onEvent(MeshEvent.NodeSeen(1, "a", null, true, 0, role = "ROUTER"), 0) }
        val o = s.orb(1)!!
        val st = s.look.style(o)
        assertEquals(1.0, st.brightness, 0.0)
        val version = o.factsVersion
        s.onEvent(MeshEvent.NodeSeen(1, "a", null, true, 0, role = "ROUTER"), 0)
        assertEquals(version, o.factsVersion)
        s.onEvent(MeshEvent.Health(1, 80, 3.3f, 3600, 0), 0)
        assertNotEquals(version, o.factsVersion)
        assertTrue(s.look.style(o).brightness < 1.0)
        assertEquals(EventLook.haloScale(3600), s.look.style(o).haloScale, 1e-12)
    }
}
