package org.meshtastic.aether

import org.meshtastic.aether.mesh.GeoPoint
import org.meshtastic.aether.mesh.MeshEvent
import org.meshtastic.aether.music.MusicGenre
import org.meshtastic.aether.theme.SceneLight
import org.meshtastic.aether.visual.ConstellationVisual
import org.meshtastic.aether.visual.ContourVisual
import org.meshtastic.aether.visual.DisplayList
import org.meshtastic.aether.visual.FlatScene
import org.meshtastic.aether.visual.SceneModel
import org.meshtastic.aether.visual.SpatialScene
import org.meshtastic.aether.visual.StrandsVisual
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VisualsTest {
    @Test
    fun `every visual has a distinct lowercase id and the default is registered`() {
        val ids = Visuals.all.map { it.id }
        assertEquals(ids.toSet().size, ids.size)
        for (id in ids) assertEquals(id.lowercase(), id)
        assertSame(Visuals.default, Visuals.all.first { it.id == Visuals.default.id })
    }

    @Test
    fun `a session starts on the flag then the pinned id then the one matching the genre`() {
        val ambient = Visuals.byId("ambient")
        assertSame(ambient, Visuals.starting(ambient, "nothing", Genres.default))
        assertSame(ambient, Visuals.starting(null, "ambient", Genres.default))
        assertSame(Visuals.default, Visuals.starting(null, "a visual this build has not got", Genres.default))
        assertSame(Visuals.matching(Genres.default), Visuals.starting(null, null, Genres.default))
    }

    @Test
    fun `match genre follows the genre's suggestion and falls back to the default`() {
        for (g in Genres.all) assertSame(Visuals.byId(g.suggestedVisual ?: "") ?: Visuals.default, Visuals.matching(g))
        assertSame(Visuals.default, Visuals.matching(Suggesting("a visual this build has not got")))
        assertSame(Visuals.default, Visuals.matching(Suggesting(null)))
        assertSame(Visuals.default, Visuals.matching(Suggesting(Visuals.default.id.uppercase())))
    }

    @Test
    fun `every genre's suggestion names a registered visual`() {
        for (g in Genres.all) g.suggestedVisual?.let { assertNotNull(Visuals.byId(it), "${g.id} suggests $it") }
    }

    private class Suggesting(override val suggestedVisual: String?) : MusicGenre by Genres.default

    @Test
    fun `ids are looked up without regard to case or spaces`() {
        assertSame(Visuals.default, Visuals.byId("  AMBIENT "))
        assertNull(Visuals.byId("lava"))
    }

    @Test
    fun `the picker offers every finished visual and keeps each as a pin`() {
        assertEquals(listOf("ambient", "constellation", "contour", "strands"), Visuals.listed.map { it.id })
        assertSame(ConstellationVisual, Visuals.pinned("constellation"))
        assertSame(ContourVisual, Visuals.pinned("contour"))
        assertSame(StrandsVisual, Visuals.pinned("strands"))
        assertSame(StrandsVisual, Visuals.pinned("strands"))
    }

    @Test
    fun `a draft visual is reached by its id but never listed or kept as a pin`() {
        val drafts = Visuals.all.filter { it.experimental }
        for (d in drafts) {
            assertSame(d, Visuals.byId(d.id))
            assertTrue(d !in Visuals.listed)
            assertNull(Visuals.pinned(d.id))
        }
        assertTrue(Visuals.default in Visuals.listed)
    }

    @Test
    fun `every registered visual draws on both sides of a handover with the default`() {
        val light = SceneLight(-0x1000000, -0x1000000, 0, -1, -1, -1, dimFloor = 1.0)
        for (other in Visuals.all - Visuals.default) {
            for ((from, to) in listOf(Visuals.default to other, other to Visuals.default)) {
                val s = SceneModel(1000, from)
                for (n in 1L..40) {
                    s.onEvent(MeshEvent.NodeSeen(n, null, GeoPoint(n * 0.001, n * 0.0005), true, 0), 0)
                }
                s.update(0)
                s.switchTo(to, seconds = 4.0)
                s.update(2000)
                val flat = DisplayList()
                FlatScene().emit(s, light, 2.0, 400f, 300f, 1f, flat)
                val spatial = DisplayList()
                SpatialScene().emit(s, light, 2.0, spatial)
                assertTrue(flat.spriteCount > 0 && spatial.spriteCount > 0, "${from.id} to ${to.id}")
            }
        }
    }
}
