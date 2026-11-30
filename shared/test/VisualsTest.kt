package org.meshtastic.aether

import org.meshtastic.aether.music.MusicGenre
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
}
