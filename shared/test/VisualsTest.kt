package org.meshtastic.aether

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class VisualsTest {
    @Test
    fun `every visual has a distinct lowercase id and the default is registered`() {
        val ids = Visuals.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        for (id in ids) assertEquals(id.lowercase(), id)
        assertSame(Visuals.default, Visuals.all.first { it.id == Visuals.default.id })
    }

    @Test
    fun `a session starts on the flag then the saved id then the default`() {
        val ambient = Visuals.byId("ambient")
        assertSame(ambient, Visuals.starting(ambient, "nothing"))
        assertSame(ambient, Visuals.starting(null, "ambient"))
        assertSame(Visuals.default, Visuals.starting(null, "a visual this build has not got"))
        assertSame(Visuals.default, Visuals.starting(null, null))
    }

    @Test
    fun `ids are looked up without regard to case or spaces`() {
        assertSame(Visuals.default, Visuals.byId("  AMBIENT "))
        assertNull(Visuals.byId("lava"))
    }
}
